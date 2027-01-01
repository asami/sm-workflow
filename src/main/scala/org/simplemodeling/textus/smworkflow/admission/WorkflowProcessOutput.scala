package org.simplemodeling.textus.smworkflow.admission

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*

/** Byte access to a retained process execution selected by the workflow owner. */
private[admission] object WorkflowProcessOutput {
  final case class Stream(retainedBytes: Long, complete: Boolean)
  final case class Capture(executionId: StoredProcessExecutionId, stdout: Stream, stderr: Stream) {
    def output(stream: ProcessExecutionStream): Stream = stream match {
      case ProcessExecutionStream.Stdout => stdout
      case ProcessExecutionStream.Stderr => stderr
    }
    def complete: Boolean = stdout.complete && stderr.complete
  }
  final case class Slice(retainedBytes: Long, bytes: Vector[Byte])

  def streamC(name: String): Consequence[ProcessExecutionStream] = name match {
    case "stdout" => Consequence.success(ProcessExecutionStream.Stdout)
    case "stderr" => Consequence.success(ProcessExecutionStream.Stderr)
    case _ => Consequence.argumentFormatError("stream", "stdout or stderr", "invalid")
  }

  def streamName(stream: ProcessExecutionStream): String = stream match {
    case ProcessExecutionStream.Stdout => "stdout"
    case ProcessExecutionStream.Stderr => "stderr"
  }

  def sliceSizeC(retained: Long, offset: Long, length: Int): Consequence[Int] =
    if (offset < 0 || offset > retained || length < 1 || length > ProcessOutputRange.maximumBytes)
      Consequence.argumentFormatError("outputRange", "offset at or before EOF and length from 1 to 1048576 bytes", "invalid")
    else Consequence.success(math.min(length.toLong, retained - offset).toInt)

  def rangeC(core: ActionCall.Core, capture: Capture, stream: ProcessExecutionStream,
    offset: Long, length: Int): Consequence[Slice] = {
    val retained = capture.output(stream).retainedBytes
    for {
      expected <- sliceSizeC(retained, offset, length)
      _ <- if (capture.complete) Consequence.unit else unavailable("partial")
      result <- WorkflowManagedProcessExecution.readProcessOutputC(core, capture.executionId, stream, offset, length)
      bytes <- result match {
        case ProcessOutputRange.Bytes(content) if content.size == expected => Consequence.success(content)
        case ProcessOutputRange.Bytes(_) => unavailable("length-mismatch")
        case ProcessOutputRange.Unavailable(reason) => _unavailable_c(reason)
      }
    } yield Slice(retained, bytes)
  }

  def inlineRangeC(output: ProcessExecutionCapture, offset: Long, length: Int): Consequence[Slice] = for {
    count <- sliceSizeC(output.byteCount, offset, length)
    _ <- if (output.truncated) unavailable("partial")
      else if (output.content.size.toLong != output.byteCount) unavailable("length-mismatch") else Consequence.unit
  } yield Slice(output.byteCount, output.content.slice(offset.toInt, offset.toInt + count))

  def requireCompleteC(termination: String, truncated: Boolean): Consequence[Unit] =
    if (truncated) unavailable("partial")
    else termination match {
      case "exited" | "not-started" => Consequence.unit
      case "termination-unconfirmed" => unavailable("unconfirmed")
      case _ => unavailable("incomplete")
    }

  private def _unavailable_c[A](reason: ProcessCompletionState[?]): Consequence[A] = unavailable(reason match {
    case ProcessCompletionState.Absent => "absent"
    case ProcessCompletionState.Unfinished => "unfinished"
    case ProcessCompletionState.Partial(_) => "partial"
    case ProcessCompletionState.Unconfirmed(_) => "unconfirmed"
    case ProcessCompletionState.Corrupt => "corrupt"
    case ProcessCompletionState.Mismatch => "mismatch"
    case ProcessCompletionState.Unreadable => "unreadable"
    case ProcessCompletionState.Completed(_) => "inconsistent"
  })

  def unavailable[A](reason: String): Consequence[A] = Consequence.serviceUnavailable("retained-output-" + reason)

  def excerptC(core: ActionCall.Core, capture: Capture, stream: ProcessExecutionStream,
    firstLine: Int, lastLine: Int, maximumBytes: Int): Consequence[Option[String]] = {
    val output = capture.output(stream)
    val bytes = new ByteArrayOutputStream
    @scala.annotation.tailrec
    def _at_(offset: Long, first: Int, hasbytes: Boolean): Consequence[Option[String]] =
      if (first > lastLine || offset >= output.retainedBytes || bytes.size() > maximumBytes) {
        val enough = first > lastLine || (first == lastLine && hasbytes)
        Consequence.success(Option.when(enough && bytes.size() <= maximumBytes)(bytes.toByteArray)
          .flatMap(b => scala.util.Try(UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString
            .replace("\r\n", "\n").stripSuffix("\n")).toOption))
      } else {
        val size = (output.retainedBytes - offset).min(65536L).toInt
        rangeC(core, capture, stream, offset, size) match {
          case Consequence.Success(slice) =>
            var line = first
            var currenthasbytes = hasbytes
            val iterator = slice.bytes.iterator
            while (iterator.hasNext && line <= lastLine && bytes.size() <= maximumBytes) {
              val b = iterator.next()
              if (line >= firstLine) bytes.write(b)
              if (b == '\n'.toByte) {
                line += 1
                currenthasbytes = false
              } else currenthasbytes = true
            }
            _at_(offset + size, line, currenthasbytes)
          case Consequence.Failure(cause) => Consequence.Failure(cause)
        }
      }
    if (output.complete) _at_(0L, 1, false) else Consequence.success(None)
  }

  def textC(core: ActionCall.Core, capture: Capture, stream: ProcessExecutionStream,
    maximumBytes: Int): Consequence[String] = {
    val count = capture.output(stream).retainedBytes
    if (count > maximumBytes || count > ProcessOutputRange.maximumBytes) unavailable("diagnostic-limit-exceeded")
    else rangeC(core, capture, stream, 0L, count.max(1L).toInt).flatMap(slice =>
      Consequence(UTF_8.newDecoder().decode(ByteBuffer.wrap(slice.bytes.toArray)).toString))
  }

  def textC(core: ActionCall.Core, capture: Capture, maximumBytes: Int): Consequence[(String, String)] =
    if (capture.stdout.retainedBytes > maximumBytes.toLong - capture.stderr.retainedBytes)
      unavailable("diagnostic-limit-exceeded")
    else for {
      stdout <- textC(core, capture, ProcessExecutionStream.Stdout, maximumBytes)
      stderr <- textC(core, capture, ProcessExecutionStream.Stderr, maximumBytes)
    } yield stdout -> stderr

  def processResultC(core: ActionCall.Core, completion: ProcessExecutionCompletion[?],
    maximumBytes: Long): Consequence[ProcessExecutionResult] = {
    def _stream_(output: ProcessCompletionOutput): Stream = Stream(output.retainedBytes, output.complete)
    val capture = Capture(completion.provenance.executionId, _stream_(completion.stdout), _stream_(completion.stderr))
    def _read_c_(output: ProcessCompletionOutput, stream: ProcessExecutionStream): Consequence[ProcessExecutionCapture] = {
      val bytes = Vector.newBuilder[Byte]
      def _at_(offset: Long): Consequence[ProcessExecutionCapture] =
        if (offset == output.retainedBytes)
          Consequence.success(ProcessExecutionCapture(bytes.result(), output.byteCount, !output.complete))
        else {
          val count = (output.retainedBytes - offset).min(ProcessOutputRange.maximumBytes.toLong).toInt
          rangeC(core, capture, stream, offset, count).flatMap { slice =>
            bytes ++= slice.bytes
            _at_(offset + count)
          }
        }
      if (output.retainedBytes >= 0 && output.retainedBytes <= maximumBytes) _at_(0L)
      else unavailable("capture-limit-exceeded")
    }
    for {
      stdout <- _read_c_(completion.stdout, ProcessExecutionStream.Stdout)
      stderr <- _read_c_(completion.stderr, ProcessExecutionStream.Stderr)
    } yield ProcessExecutionResult(completion.termination, stdout, stderr, completion.artifacts,
      completion.elapsedMillis, completion.provenance.programIdentity)
  }
}
