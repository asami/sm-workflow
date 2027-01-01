package org.simplemodeling.textus.smworkflow.admission

import java.io.{InputStream, InputStreamReader, OutputStream}
import java.nio.charset.CodingErrorAction.REPORT
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import WorkflowSbtCapture.{Excerpt, ExternalReference}

/** Extract a bounded text range after the owner File read has verified the
  * complete artifact digest. Keep the archived JSON format and validate both
  * streams without materializing their decoded bodies.
  */
private[admission] object WorkflowSbtExcerpt {
  private val _stdout_prefix = ",\"stdout\":{\"contentBase64\":\""
  private val _stderr_prefix = ",\"stderr\":{\"contentBase64\":\""
  private val _header_search_bytes = 256

  private final case class Stream(start: Int, encodedBytes: Int, byteCount: Int, truncated: Boolean) {
    def end: Int = start + encodedBytes
    def suffix: String = s"""","byteCount":$byteCount,"truncated":$truncated}"""
  }

  def canonicalLayout(bytes: Vector[Byte], reference: ExternalReference, facts: WorkflowSbtValidation.Facts): Boolean =
    _streams(bytes, reference, facts).nonEmpty

  def read(bytes: Vector[Byte], reference: ExternalReference, facts: WorkflowSbtValidation.Facts,
    range: ReviewCheckEvidence.Range): Option[Excerpt] =
    _streams(bytes, reference, facts).map { case (stdout, stderr) =>
      val out = _scan(bytes, stdout, Option.when(range.stream == "stdout")(range))
      val err = _scan(bytes, stderr, Option.when(range.stream == "stderr")(range))
      val value = for {
        first <- out
        second <- err
        excerpt <- if (range.stream == "stdout") first else second
      } yield excerpt
      Excerpt(value, bytes.size.toLong, out.fold(0L)(_ => stdout.byteCount.toLong) +
        err.fold(0L)(_ => stderr.byteCount.toLong), value.fold(0)(_.getBytes(UTF_8).length), legacyHydration = false)
    }

  /** Decode only the Base64 groups that overlap the requested byte interval. */
  def range(bytes: Vector[Byte], reference: ExternalReference, facts: WorkflowSbtValidation.Facts,
    stdout: Boolean, offset: Int, count: Int): Option[Vector[Byte]] =
    _streams(bytes, reference, facts).flatMap { case (out, err) =>
      val stream = if (stdout) out else err
      if (stream.truncated || offset < 0 || count < 0 || offset.toLong + count > stream.byteCount) None
      else if (count == 0) Some(Vector.empty)
      else {
        val first = offset / 3
        val last = (offset.toLong + count + 2L) / 3L
        val encoded = bytes.slice(stream.start + first * 4, (stream.start + last * 4L).toInt)
        scala.util.Try(Base64.getDecoder.decode(encoded.toArray)).toOption.map(
          _.slice(offset % 3, offset % 3 + count).toVector).filter(_.size == count)
      }
    }

  private def _streams(bytes: Vector[Byte], reference: ExternalReference,
    facts: WorkflowSbtValidation.Facts): Option[(Stream, Stream)] = {
    val owner = WorkflowSbtCapture.artifactHeader(reference.association, facts)
    def fragment(start: Int, end: Int): String = new String(bytes.slice(start, end).toArray, UTF_8)
    def slice(start: Int, count: Long, truncated: Boolean): Option[Stream] = {
      val size = ((count + 2) / 3) * 4
      Option.when(start >= 0 && count <= bytes.size && size <= bytes.size.toLong - start)(
        Stream(start, size.toInt, count.toInt, truncated))
    }
    def emptyCapture(name: String, truncated: Boolean): String =
      s""","$name":{"contentBase64":"","byteCount":0,"truncated":$truncated}"""
    val ownerBytes = owner.getBytes(UTF_8)
    val start = ownerBytes.length
    if (start >= bytes.size || !bytes.iterator.take(start).sameElements(ownerBytes.iterator)) return None
    val head = fragment(start, math.min(start + _header_search_bytes, bytes.size))
    val marker = head.indexOf(_stdout_prefix)
    for {
      _ <- Option.when(marker >= 0)(())
      out <- slice(start + marker + _stdout_prefix.length, reference.stdoutBytes, reference.stdoutTruncated)
      boundary = out.suffix + _stderr_prefix
      _ <- Option.when(fragment(out.end, out.end + boundary.length) == boundary)(())
      err <- slice(out.end + boundary.length, reference.stderrBytes, reference.stderrTruncated)
      _ <- Option.when(bytes.size - err.end <= _header_search_bytes)(())
      tail = fragment(err.end, bytes.size)
      _ <- Option.when(tail.startsWith(err.suffix) && tail.endsWith("}}"))(())
      shell = "{" + head.take(marker) + emptyCapture("stdout", out.truncated) +
        emptyCapture("stderr", err.truncated) + tail.drop(err.suffix.length).dropRight(1)
      process <- io.circe.parser.parse(shell).toOption.flatMap(WorkflowSbtCapture.decode(_).toOption)
      _ <- Option.when(WorkflowSbtCapture.encode(process).noSpaces == shell &&
        WorkflowSbtCapture.structurallyValid(process, facts) &&
        WorkflowSbtCapture.termination(process) == reference.termination &&
        WorkflowSbtCapture.exitCode(process) == reference.exitCode)(())
    } yield (out, err)
  }

  private def _scan(bytes: Vector[Byte], stream: Stream,
    range: Option[ReviewCheckEvidence.Range]): Option[Option[String]] = {
    if (!WorkflowSbtCapture._canonical_padding(stream.encodedBytes, stream.byteCount,
      index => bytes(stream.start + index).toInt)) return None
    val raw = bytes.slice(stream.start, stream.end).iterator
    val encoded = new InputStream {
      override def read(): Int = if (raw.hasNext) raw.next() & 0xff else -1
    }
    val input = Base64.getDecoder.wrap(encoded)
    final class Counter extends java.io.FilterInputStream(input) {
      var consumed = 0L
      override def read(): Int = {
        val value = in.read()
        if (value >= 0) consumed += 1
        value
      }
      override def read(destination: Array[Byte], offset: Int, length: Int): Int = {
        val n = in.read(destination, offset, length)
        if (n > 0) consumed += n
        n
      }
    }
    val counter = new Counter
    try {
      val text = if (stream.truncated) {
        counter.transferTo(OutputStream.nullOutputStream())
        Option.empty[String]
      } else {
        val reader = new InputStreamReader(counter,
          UTF_8.newDecoder().onMalformedInput(REPORT).onUnmappableCharacter(REPORT))
        _scan_text(reader, range)
      }
      Option.when(!raw.hasNext && counter.consumed == stream.byteCount)(text)
    } catch {
      case _: java.io.IOException => None
    } finally input.close()
  }

  private def _scan_text(reader: InputStreamReader, range: Option[ReviewCheckEvidence.Range]): Option[String] = {
    val buffer = new Array[Char](8192)
    val excerpt = new java.lang.StringBuilder()
    val from = range.fold(Int.MaxValue)(_.firstLine)
    val through = range.fold(0)(_.lastLine)
    var line = 1L
    var overflow = false
    var size = reader.read(buffer)
    while (size >= 0) {
      var index = 0
      while (index < size) {
        val character = buffer(index)
        if (character == 0) throw new java.io.IOException("NUL in capture text")
        if (line >= from && line <= through && !overflow) {
          if (excerpt.length == ReviewCheckEvidence.maximumExcerptBytes) overflow = true
          else excerpt.append(character)
        }
        if (character == '\n') line += 1
        index += 1
      }
      size = reader.read(buffer)
    }
    Option.when(!overflow && line >= through && excerpt.length > 0)(excerpt.toString)
      .filter(_.getBytes(UTF_8).length <= ReviewCheckEvidence.maximumExcerptBytes)
  }
}
