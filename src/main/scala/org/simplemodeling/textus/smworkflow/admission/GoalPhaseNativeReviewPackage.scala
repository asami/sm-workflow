package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitBlobContent, GitObjectId, GitOperation, GitPath, GitSelectionId, GitSelectionParameters}
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.{FileReadPolicy, FileTarget, WorkspaceFilePath, WorkspaceId}

/** Supply a complete issued patch with text observed from its frozen candidate tree.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec. 28, 2026
  */
private[admission] object GoalPhaseNativeReviewPackage {
  private val _regular_modes = Set("100644", "100755")
  private val _source_bytes = 16 * 1024 * 1024
  /** Each one is a Git process. */
  private val _git_reads = 64
  private val _index = "index ([0-9a-f]{4,64})\\.\\.([0-9a-f]{4,64})(?: (100644|100755))?".r
  private val _hunk = "@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@(?: .*)?".r
  private val _no_line_end = "\\ No newline at end of file\n"

  private enum Change {
    case Added, Modified, Deleted, ModeOnly
  }

  private final case class Range(offset: Int, count: Int) {
    def end: Int = offset + count
  }

  private final case class Hunk(before: Range, after: Range, candidate: Vector[String], removed: Vector[String])
  private final case class Patch(path: String, change: Change, mode: String, blob: Option[String], hunks: Vector[Hunk])
  private final case class File(name: String, content: String) {
    def bytes: Int = Json.obj("name" -> Json.fromString(name),
      "content" -> Json.fromString(content)).noSpaces.getBytes(UTF_8).length
  }
  final case class MaterialObservation(files: Option[Vector[(String, String)]], minimumBytes: Option[Long])

  /** Check the complete captured instruction set after packet compaction and
    * grouping, before a provider can see it. Source-range follow-up does not
    * replace this candidate-bound contract. Legacy packets have no capture. */
  private[admission] def strategyApplicationMatches(packet: Json): Boolean = {
    val contract = packet.hcursor.downField("contract")
    contract.downField("strategyApplication").focus match {
      case None => true
      case Some(raw) => raw.as[GoalPhaseStepStrategy.Application].toOption.exists { application =>
        val plan = contract.downField("selectedPlan")
        GoalPhaseStepStrategy.applicationValid(application) &&
          packet.hcursor.get[String]("kind").toOption.contains(application.workKind) &&
          packet.hcursor.downField("candidate").get[String]("head").toOption.contains(application.candidate.head) &&
          packet.hcursor.downField("candidate").get[String]("tree").toOption.contains(application.candidate.tree) &&
          plan.get[String]("identity").toOption.contains(application.planIdentity) &&
          plan.get[String]("revision").toOption.contains(application.planRevision) &&
          contract.get[Option[String]]("stepIdentity").toOption.contains(application.step)
      }
    }
  }

  def deletedName(path: String): String = s"$path [deleted from candidate]"

  val addedContent: String = "[Complete candidate text for this file is in the issued diff.]"
  private val _bounded_source_schema = "sm-workflow.review-source-selection.v1"

  private[admission] def selectedRanges(content: String): Option[Vector[GoalPhaseBoundedContext.EvidenceRange]] = for {
    json <- io.circe.parser.parse(content).toOption
    if json.hcursor.get[String]("schema").toOption.contains(_bounded_source_schema)
    path <- json.hcursor.get[String]("path").toOption
    rows <- json.hcursor.get[Vector[Json]]("ranges").toOption
    ranges <- _sequence(rows.map(row => for {
      first <- row.hcursor.get[Int]("firstLine").toOption
      last <- row.hcursor.get[Int]("lastLine").toOption
      if first > 0 && last >= first
    } yield GoalPhaseBoundedContext.EvidenceRange(path, first, last)))
  } yield ranges

  private[admission] def hasSourceGaps(packet: String): Boolean = io.circe.parser.parse(packet).toOption.exists { json =>
    if (GoalPhaseApiReview.selectedPackage(json)) !undecidedConditions(packet).exists(_.isEmpty)
    else json.hcursor.get[Vector[Json]]("files").toOption
      .exists(_.exists(file => file.hcursor.get[String]("content").toOption.exists(selectedRanges(_).nonEmpty)))
  }

  /** The conditions that a selected package cannot decide, with the retained answer to its one request.
    * `None` is a package or an answer that does not belong to this review. */
  private[admission] def undecidedConditions(packet: String, followup: Option[String] = None): Option[Vector[String]] = for {
    json <- io.circe.parser.parse(packet).toOption
    first <- json.hcursor.downField("evidence").focus.flatMap(GoalPhaseBoundedContext.undecided)
    rest <- followup.filterNot(_check_answer).fold(Some(first))(_undecided_after(json, _))
  } yield rest

  /** The deciding review cannot accept while any referenced group result is only a preview. */
  private[admission] def groupResultsSupplied(packet: String, followup: Option[String]): Boolean = {
    val missing = io.circe.parser.parse(packet).toOption.toVector.flatMap(_.hcursor.downField("evidence").downField("manifest")
      .get[Vector[Json]]("available").getOrElse(Vector.empty))
      .filter(_.hcursor.get[String]("kind").contains(WorkflowEvidenceSplit.groupDetailRelation))
      .flatMap(_.hcursor.get[String]("id").toOption)
    val supplied = followup.flatMap(io.circe.parser.parse(_).toOption).toVector.flatMap(_.hcursor.downField("evidence")
      .get[Vector[Json]]("evidence").getOrElse(Vector.empty)).flatMap(_.hcursor.get[String]("evidence").toOption).toSet
    missing.forall(supplied)
  }

  /** Lines of a check output leave the conditions as they were. */
  private def _check_answer(followup: String): Boolean = io.circe.parser.parse(followup).toOption
    .exists(_.hcursor.get[String]("schema").toOption.contains("sm-workflow.review-check-followup.v1"))

  private def _undecided_after(packet: Json, followup: String): Option[Vector[String]] = for {
    addition <- io.circe.parser.parse(followup).toOption
    if addition.hcursor.get[String]("schema").toOption.contains(GoalPhaseApiReview.evidenceFollowupSchema)
    candidate <- packet.hcursor.downField("candidate").get[String]("tree").toOption
    work <- packet.hcursor.get[String]("continuationId").toOption
    checks <- packet.hcursor.get[String]("checksReceipt").toOption
    request <- addition.hcursor.downField("request").focus
    envelope = Json.obj("outcome" -> Json.fromString("insufficient-context"),
      "summary" -> Json.fromString("retained evidence"), "findings" -> Json.arr(), "missingEvidence" -> request)
    // The request was admitted when its evidence was collected, with names that the manifest does not list.
    admitted <- GoalPhaseApiReview.reviewMissingItems(packet.noSpaces, envelope, work, candidate, checks, _ => true)
    evidence <- addition.hcursor.downField("evidence").focus
    if evidence.hcursor.get[String]("candidate").toOption.contains(candidate) &&
      evidence.hcursor.get[Vector[String]]("requested").toOption.contains(admitted.evidence)
    before <- packet.hcursor.downField("evidence").get[Vector[Json]]("conditions").toOption
    after <- evidence.hcursor.get[Vector[Json]]("conditions").toOption
    if before.map(_.hcursor.get[String]("id").toOption) == after.map(_.hcursor.get[String]("id").toOption)
    rest <- GoalPhaseBoundedContext.undecided(evidence)
  } yield rest

  /** A single allowed source request must be able to fill every omitted line. */
  private[admission] def singleFollowupCompletable(packet: String): Boolean = {
    val gaps = for {
      json <- io.circe.parser.parse(packet).toOption
      files <- json.hcursor.get[Vector[Json]]("files").toOption
      missing <- _sequence(files.flatMap(_.hcursor.get[String]("content").toOption)
        .filter(content => selectedRanges(content).nonEmpty).map { content => for {
          descriptor <- io.circe.parser.parse(content).toOption
          count <- descriptor.hcursor.get[Int]("lineCount").toOption.filter(_ >= 0)
          ranges <- selectedRanges(content)
          if ranges.forall(r => r.lastLine <= count)
        } yield {
          val spans = ranges.map(r => r.firstLine -> r.lastLine).sortBy(_._1)
          val (end, holes) = spans.foldLeft((0, Vector.empty[(Int, Int)])) { case ((previous, found), (first, last)) =>
            (math.max(previous, last), found ++ Option.when(first > previous + 1)((previous + 1) -> (first - 1)))
          }
          holes ++ Option.when(end < count)((end + 1) -> count)
        } })
    } yield missing.flatten
    gaps.exists(value => value.size == 1 && value.head._2.toLong - value.head._1 < 500)
  }

  /** Only the exact retained follow-up may fill omitted lines of the same tree blob. */
  private[admission] def sourceGapsClosed(packet: String, followup: String): Boolean =
    io.circe.parser.parse(packet).toOption.filter(GoalPhaseApiReview.selectedPackage)
      .fold(_source_gaps_closed(packet, followup))(_ => undecidedConditions(packet, Some(followup)).exists(_.isEmpty))

  private def _source_gaps_closed(packet: String, followup: String): Boolean = {
    val checked = for {
      original <- io.circe.parser.parse(packet).toOption
      addition <- io.circe.parser.parse(followup).toOption
      if addition.hcursor.get[String]("schema").toOption.contains("sm-workflow.review-source-followup.v1")
      candidate <- original.hcursor.downField("candidate").get[String]("tree").toOption
      work <- original.hcursor.get[String]("continuationId").toOption
      checks <- original.hcursor.get[String]("checksReceipt").toOption
      request <- addition.hcursor.downField("request").focus
      envelope = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("retained source"), "findings" -> Json.arr(), "missingEvidence" -> request)
      admitted <- GoalPhaseApiReview.reviewMissingSource(packet, envelope, work, candidate, checks)
      evidence <- addition.hcursor.downField("evidence").focus
      if evidence.hcursor.get[String]("candidate").toOption.contains(candidate) &&
        evidence.hcursor.get[String]("work").toOption.contains(work) &&
        evidence.hcursor.get[String]("criterion").toOption.contains(admitted.criterion)
      ranges <- evidence.hcursor.get[Vector[Json]]("ranges").toOption.filter(_.size == 1)
      row = ranges.head.hcursor
      path <- row.get[String]("path").toOption.filter(_ == admitted.path)
      blob <- row.get[String]("blob").toOption.filter(b => admitted.blob.isEmpty || b == admitted.blob)
      first <- row.get[Int]("firstLine").toOption.filter(_ == admitted.firstLine)
      last <- row.get[Int]("lastLine").toOption.filter(_ == admitted.lastLine)
      files <- original.hcursor.get[Vector[Json]]("files").toOption
      gaps <- _sequence(files.flatMap(_.hcursor.get[String]("content").toOption).filter(c => selectedRanges(c).nonEmpty).map { content =>
        for {
          json <- io.circe.parser.parse(content).toOption
          c = json.hcursor
          name <- c.get[String]("path").toOption
          id <- c.get[String]("blob").toOption
          count <- c.get[Int]("lineCount").toOption.filter(_ >= 0)
          prior <- selectedRanges(content)
        } yield {
          val all = prior.map(r => r.firstLine -> r.lastLine) ++
            Option.when(name == path && id == blob)(first -> last).toVector
          val end = all.sortBy(_._1).foldLeft(0) { case (covered, (start, finish)) =>
            if (start <= covered + 1 && finish >= start) math.max(covered, finish) else covered
          }
          end >= count
        }
      })
    } yield gaps.nonEmpty && gaps.forall(identity)
    checked.contains(true)
  }

  def addedMarkersMatch(changedPaths: Vector[String], diff: String, markerPaths: Vector[String]): Boolean =
    markerPaths.isEmpty || _patches(changedPaths, diff).exists { patches =>
      val added = patches.collect { case patch if patch.change == Change.Added => patch.path }.toSet
      markerPaths.forall(added.contains)
    }

  /** Expand compact added-file markers only for local dependency analysis. */
  private[admission] def partitionSources(changedPaths: Vector[String], diff: String,
    files: Vector[(String, String)]): Option[Vector[(String, String)]] = for {
    patches <- _patches(changedPaths, diff)
    bypath = patches.map(p => p.path -> p).toMap
    sources <- _sequence(files.map { (name, content) =>
      if (content != addedContent) Some(name -> content)
      else bypath.get(name).filter(_.change == Change.Added).flatMap { patch =>
        patch.hunks match {
          case Vector(hunk) => Some(name -> hunk.candidate.mkString)
          case _ => None
        }
      }
    })
  } yield sources

  private[admission] def materialMarkersMatch(changedPaths: Vector[String], diff: String,
    files: Vector[(String, String)]): Boolean = _patches(changedPaths, diff).exists { patches =>
    val bypath = patches.map(p => p.path -> p.change).toMap
    files.forall { (name, content) =>
      if (name.endsWith(" [deleted from candidate]")) {
        val path = name.stripSuffix(" [deleted from candidate]")
        content.isEmpty && bypath.get(path).contains(Change.Deleted)
      } else if (content == addedContent) bypath.get(name).contains(Change.Added)
      else !bypath.get(name).contains(Change.Deleted)
    }
  }

  /** The limit is the encoded files-array budget after reserving the rest of the review packet. */
  def materialC(core: ActionCall.Core, tree: String, changedPaths: Vector[String],
    diff: String, limit: Int, requiredPaths: Vector[String] = Vector.empty): Consequence[Option[Vector[(String, String)]]] =
    measuredMaterialC(core, tree, changedPaths, diff, limit, requiredPaths).map(_.files)

  def measuredMaterialC(core: ActionCall.Core, tree: String, changedPaths: Vector[String],
    diff: String, limit: Int, requiredPaths: Vector[String], allowBounded: Boolean = true): Consequence[MaterialObservation] =
    assembleMeasuredC(changedPaths, diff, limit, paths => _read_c(core, tree, paths), requiredPaths, allowBounded)

  /** Compare immutable trees; a failed observation must not look like an empty delta. */
  def interveningC(core: ActionCall.Core, prior: GoalPhaseNativeReview.Prior,
    candidate: GoalPhaseOrderedProgression.Snapshot, checks: String): Consequence[GoalPhaseNativeReview.InterveningEvidence] = {
    def evidence(changes: Option[Vector[GoalPhaseNativeReview.ChangedBlob]], reason: Option[String]) =
      GoalPhaseNativeReview.InterveningEvidence(prior.candidate, candidate, prior.resultIdentity,
        prior.checksReceipt, checks, changes, reason)
    val observed = for {
      before <- GitObjectId.parseC(prior.candidate.tree)
      after <- GitObjectId.parseC(candidate.tree)
      changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    } yield evidence(Some(changes.map(change => GoalPhaseNativeReview.ChangedBlob(change.path.value,
      change.oldMode, change.newMode, change.oldBlob.map(_.value), change.newBlob.map(_.value), change.status))), None)
    observed.recoverWith(_ => Consequence.success(evidence(None, Some("immutable tree changes unavailable; broaden review"))))
  }

  /** Resolve one follow-up only through tree entries and blobs from the
    * binding's immutable candidate. No worktree content is consulted. */
  private[admission] def resolveFollowupC(core: ActionCall.Core,
    binding: GoalPhaseBoundedContext.FollowupBinding, request: GoalPhaseBoundedContext.FollowupRequest,
    limit: Int, includePrior: Boolean = true): Consequence[Either[String, GoalPhaseBoundedContext.FollowupPacket]] = {
    import GoalPhaseBoundedContext.*
    if (binding == null || request == null || request.ranges == null ||
        request.work != binding.work || request.candidate != binding.candidate || request.criterion != binding.criterion)
      Consequence.success(Left("crossed-context"))
    else if (request.ranges.isEmpty || request.ranges.exists(range => range == null || range.path == null || range.path.isEmpty) ||
        binding.allowedPaths == null || request.ranges.exists(range => !binding.allowedPaths.contains(range.path)))
      Consequence.success(Left("invalid-range"))
    else {
      val names = request.ranges.map(_.path).distinct
      val paths = _sequence(names.map(GitPath.parseC(_).toOption))
      paths match {
        case None => Consequence.success(Left("invalid-range"))
        case Some(selected) => _read_c(core, binding.candidate, selected).map { rows =>
          val sources = names.zip(rows).flatMap { (name, entry) => entry.flatMap { (mode, blob, content) =>
            Option.when(_regular_modes(mode))(_source_text(content)).flatten.map(text =>
              EvidenceSource(name, binding.candidate, blob, text))
          } }
          resolveFollowup(binding, request, sources, limit, includePrior)
        }.recoverWith(_ => Consequence.success(Left("source-unavailable")))
      }
    }
  }

  /** A source replacement can be compared only against its complete retained blob. */
  def completeFilesC(core: ActionCall.Core, tree: String, paths: Vector[String]): Consequence[Vector[(String, String)]] = for {
    selected <- paths.foldLeft(Consequence.success(Vector.empty[GitPath]))((prior, path) =>
      prior.flatMap(found => GitPath.parseC(path).map(found :+ _)))
    observed <- _read_c(core, tree, selected)
  } yield paths.zip(observed).flatMap { (path, entry) =>
    _whole_source(path, entry).map(value => value.name -> value.content)
  }

  private val _empty_trees = Map(40 -> "4b825dc642cb6eb9a060e54bf8d69288fbee4904",
    64 -> "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321")

  /** A tree never changes, so one operation reads the sources of a candidate once. */
  private val _candidate_index = new java.util.concurrent.atomic.AtomicReference(
    Option.empty[((String, Vector[String]), WorkflowEvidenceSelection.Index)])

  private[admission] def candidateIndexC(core: ActionCall.Core, tree: String,
    named: Vector[String]): Consequence[WorkflowEvidenceSelection.Index] = {
    val key = tree -> named.filterNot(_.endsWith(".scala")).distinct.sorted
    _candidate_index.get.collect { case (known, index) if known == key => index }.map(Consequence.success).getOrElse(
      candidateSourcesC(core, tree, named).map { files =>
        val index = WorkflowEvidenceSelection.Index.of(files)
        _candidate_index.set(Some(key -> index))
        index
      })
  }

  /** Every Scala source of the candidate and the other named files. One listing names the blobs. The worktree
    * supplies a text only when it is exactly the listed blob. Git supplies a small number of other texts. */
  private[admission] def candidateSourcesC(core: ActionCall.Core, tree: String,
    named: Vector[String]): Consequence[Vector[WorkflowEvidenceSelection.SourceFile]] = for {
    objectid <- GitObjectId.parseC(tree)
    empty <- _empty_trees.get(tree.length).map(GitObjectId.parseC)
      .getOrElse(Consequence.stateConflict("The candidate tree has an unknown object format"))
    rows <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(empty, objectid)).flatMap(_.valueC)
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    limits <- ResourceReadLimits.createC(_source_bytes)
    selected = rows.filter(row => _regular_modes(row.newMode) && (row.path.value.endsWith(".scala") || named.contains(row.path.value)))
    sources <- selected.foldLeft(Consequence.success(Vector.empty[WorkflowEvidenceSelection.SourceFile] -> 0)) { (prior, row) =>
      prior.flatMap { (found, read) =>
        val blob = row.newBlob.map(_.value).getOrElse("")
        val worktree = WorkspaceFilePath.parseC(row.path.value).flatMap(path =>
          WorkflowFileExecution.readTextC(core, FileTarget(workspace), path, FileReadPolicy(limits)))
          .map(_.text).recoverWith(_ => Consequence.success(None))
        worktree.flatMap(_.filter(text => GoalPhaseBoundedContext.blobId(tree, text).contains(blob)) match {
          case Some(text) => Consequence.success(Some(text) -> read)
          case None if read >= _git_reads => Consequence.stateConflict("The worktree differs from the candidate in too many files")
          case None => row.newBlob.map(id => WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(id))
            .flatMap(_.valueC).map(_source_text)).getOrElse(Consequence.success(None)).map(_ -> (read + 1))
        }).map((text, count) => (found ++ text.map(WorkflowEvidenceSelection.SourceFile(row.path.value, blob, _))) -> count)
      }
    }.map(_._1)
  } yield sources

  private[admission] def assembleC(changedPaths: Vector[String], diff: String, limit: Int,
    readC: Vector[GitPath] => Consequence[Vector[Option[(String, String, GitBlobContent)]]],
    requiredPaths: Vector[String] = Vector.empty): Consequence[Option[Vector[(String, String)]]] =
    assembleMeasuredC(changedPaths, diff, limit, readC, requiredPaths).map(_.files)

  private[admission] def assembleMeasuredC(changedPaths: Vector[String], diff: String, limit: Int,
    readC: Vector[GitPath] => Consequence[Vector[Option[(String, String, GitBlobContent)]]],
    requiredPaths: Vector[String], allowBounded: Boolean = true): Consequence[MaterialObservation] = {
    val unavailable = MaterialObservation(None, None)
    val prepared = for {
      patches <- _patches(changedPaths, diff)
      extra = requiredPaths.distinct.filterNot(changedPaths.contains)
      paths <- _sequence((changedPaths ++ extra).map(GitPath.parseC(_).toOption))
      if limit >= 2
    } yield (patches, extra, paths)
    prepared match {
      case None => Consequence.success(unavailable)
      case Some((patches, extra, paths)) => readC(paths).map { rows =>
        if (rows.size != paths.size) unavailable
        else {
          val changed = patches.zip(rows).map((patch, row) => _source(patch, row))
          // An owned source file is part of the issued review scope. A lexical
          // name match cannot prove that an abbreviated declaration (or its
          // dependencies) contains all material needed by the reviewer.
          val unchanged = extra.zip(rows.drop(patches.size)).map { (path, row) =>
            _whole_source(path, row)
          }
          _sequence(changed ++ unchanged).fold(unavailable) { files =>
            val full = _fit(files, limit)
            if (full.files.nonEmpty || !allowBounded) full
            else {
              val selected = patches.zip(rows).zip(files).map { case ((patch, row), file) =>
                if (patch.change == Change.Added || patch.change == Change.Deleted) Some(file)
                else _bounded_source(patch.path, row, patch.hunks.map(_.after))
              } ++ extra.zip(rows.drop(patches.size)).map((path, row) => _bounded_source(path, row, Vector.empty))
              _sequence(selected).fold(full) { value =>
                val bounded = _fit(value, limit)
                if (bounded.files.nonEmpty) bounded else full
              }
            }
          }
        }
      }.recoverWith(_ => Consequence.success(unavailable))
    }
  }

  private def _read_c(core: ActionCall.Core, tree: String,
    paths: Vector[GitPath]): Consequence[Vector[Option[(String, String, GitBlobContent)]]] = for {
    objectid <- GitObjectId.parseC(tree)
    identity <- GitSelectionId.parseC("review-package-files")
    selected = GitSelectionParameters(identity, paths)
    rows <- WorkflowManagedProcessExecution.executePurposeC(core, GitOperation.TreeEntries(objectid, identity), selected).flatMap(_.valueC)
    _ <- if (rows.map(_.path) == paths) Consequence.unit
      else Consequence.stateConflict("The selected candidate tree did not return its exact review paths")
    observed <- rows.foldLeft(Consequence.success(Vector.empty[Option[(String, String, GitBlobContent)]])) { (prior, row) =>
      prior.flatMap { values =>
        row.entry match {
          case None => Consequence.success(values :+ None)
          case Some(entry) => WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(entry.blob))
            .flatMap(_.valueC).map(content => values :+ Some((entry.mode, entry.blob.value, content)))
        }
      }
    }
  } yield observed

  private def _patches(paths: Vector[String], diff: String): Option[Vector[Patch]] = {
    if (paths.isEmpty || paths.distinct.size != paths.size || diff.isEmpty || !diff.endsWith("\n") ||
        diff.contains('\u0000') || paths.exists(path => path.exists(c => c.isControl || c == '"' || c == '\\'))) None
    else {
      val lines = _lines(diff)
      val byheader = paths.map(path => s"diff --git a/$path b/$path\n" -> path).toMap
      val (leading, sections) = _split_at(lines, "diff --git ")
      val parsed = _sequence(sections.map(section => byheader.get(section.head).flatMap(_patch(_, section.tail))))
      parsed.filter(values => leading.isEmpty && values.map(_.path).sorted == paths.sorted)
        .map(values => {
          val bypath = values.map(value => value.path -> value).toMap
          paths.map(bypath)
        })
    }
  }

  private def _patch(path: String, section: Vector[String]): Option[Patch] = {
    val (header, chunks) = _split_at(section, "@@ ")
    val before = s"--- a/$path"
    val after = s"+++ b/$path"
    val lines = header.map(_.stripSuffix("\n"))
    val parsed = _sequence(chunks.map(_parse_hunk))
    val shape = lines match {
      case Vector(_index(old, current, mode), from, to) if from == before && to == after &&
          _object(old) && _object(current) && Option(mode).exists(_regular_modes) =>
        Some((Change.Modified, mode, Some(current)))
      case Vector(oldmode, newmode, _index(old, current, mode), from, to) if from == before && to == after &&
          _regular_pair(oldmode, newmode) && _object(old) && _object(current) && Option(mode).isEmpty =>
        Some((Change.Modified, newmode.stripPrefix("new mode "), Some(current)))
      case Vector(oldmode, newmode) if _regular_pair(oldmode, newmode) =>
        Some((Change.ModeOnly, newmode.stripPrefix("new mode "), None))
      case Vector(newmode, _index(old, current, mode), "--- /dev/null", to) if to == after &&
          _mode(newmode, "new file mode ") && old.forall(_ == '0') && _object(current) && Option(mode).isEmpty =>
        Some((Change.Added, newmode.stripPrefix("new file mode "), Some(current)))
      case Vector(oldmode, _index(old, current, mode), from, "+++ /dev/null") if from == before &&
          _mode(oldmode, "deleted file mode ") && _object(old) && current.forall(_ == '0') && Option(mode).isEmpty =>
        Some((Change.Deleted, oldmode.stripPrefix("deleted file mode "), None))
      case _ => None
    }
    for {
      (change, mode, blob) <- shape
      hunks <- parsed
      if _valid_hunks(change, hunks)
    } yield Patch(path, change, mode, blob, hunks)
  }

  private def _mode(line: String, prefix: String): Boolean =
    line.startsWith(prefix) && _regular_modes(line.stripPrefix(prefix))

  private def _regular_pair(before: String, after: String): Boolean =
    _mode(before, "old mode ") && _mode(after, "new mode ") &&
      before.stripPrefix("old mode ") != after.stripPrefix("new mode ")

  private def _object(value: String): Boolean = value.exists(_ != '0')

  private def _parse_hunk(raw: Vector[String]): Option[Hunk] =
    raw.head.stripSuffix("\n") match {
      case _hunk(oldstart, oldcount, newstart, newcount) => for {
        before <- _range(oldstart, oldcount)
        after <- _range(newstart, newcount)
        body <- raw.tail.foldLeft(Option(Vector.empty[String])) { (prior, line) => prior.flatMap { lines =>
          if (line == _no_line_end)
            lines.lastOption.filter(_.endsWith("\n")).map(last => lines.updated(lines.size - 1, last.stripSuffix("\n")))
          else Option.when(line.nonEmpty && " +-".contains(line.head))(lines :+ line)
        } }
        if body.exists(line => !line.startsWith(" "))
        candidate = body.filterNot(_.startsWith("-")).map(_.drop(1))
        if before.count == body.count(!_.startsWith("+")) && after.count == candidate.size
      } yield Hunk(before, after, candidate, body.filter(_.startsWith("-")).map(_.drop(1)))
      case _ => None
    }

  private def _range(start: String, count: String): Option[Range] = for {
    line <- start.toIntOption
    length <- Option(count).fold(Option(1))(_.toIntOption)
    if length == 0 || line > 0
    offset = if (length == 0) line else line - 1
    if length <= Int.MaxValue - offset
  } yield Range(offset, length)

  private def _valid_hunks(change: Change, hunks: Vector[Hunk]): Boolean = change match {
    case Change.ModeOnly => hunks.isEmpty
    case Change.Added => hunks match {
      case Vector(hunk) => hunk.before == Range(0, 0) && hunk.after.offset == 0 && hunk.after.count > 0
      case _ => false
    }
    case Change.Deleted => hunks match {
      case Vector(hunk) => hunk.after == Range(0, 0) && hunk.before.offset == 0 && hunk.before.count > 0
      case _ => false
    }
    case Change.Modified => hunks.nonEmpty && hunks.foldLeft(Option((0, 0))) { (prior, hunk) =>
      prior.flatMap { (oldend, newend) =>
        val gap = hunk.before.offset - oldend
        Option.when(gap >= 0 && gap == hunk.after.offset - newend)((hunk.before.end, hunk.after.end))
      }
    }.nonEmpty
  }

  private def _source(patch: Patch, entry: Option[(String, String, GitBlobContent)]): Option[File] =
    if (patch.change == Change.Deleted) Option.when(entry.isEmpty)(File(deletedName(patch.path), ""))
    else for {
      (mode, objectid, blob) <- entry
      if _regular_modes(mode) && mode == patch.mode && patch.blob.forall(objectid.startsWith)
      text <- _source_text(blob).filter(_.nonEmpty)
      lines = _lines(text)
      if patch.hunks.forall(h => h.after.end <= lines.size && lines.slice(h.after.offset, h.after.end) == h.candidate)
      if patch.change != Change.Added || patch.hunks.head.after.count == lines.size
    } yield {
      val content = if (patch.change == Change.Added) addedContent else text
      File(patch.path, content)
    }

  private def _whole_source(path: String, entry: Option[(String, String, GitBlobContent)]): Option[File] = for {
    (mode, _, blob) <- entry
    if _regular_modes(mode)
    text <- _source_text(blob)
  } yield File(path, text)

  /** Selected context is explicitly incomplete; it cannot itself authorize a verdict. */
  private def _bounded_source(path: String, entry: Option[(String, String, GitBlobContent)],
    hunks: Vector[Range]): Option[File] = for {
    (mode, blob, content) <- entry
    if _regular_modes(mode)
    source <- _source_text(content)
    lines = _lines(source)
    spans = hunks.filter(_.count > 0).map(h => (math.max(0, h.offset - 12), math.min(lines.size, h.end + 12)))
      .sortBy(_._1).foldLeft(Vector.empty[(Int, Int)]) { (acc, next) =>
        if (acc.nonEmpty && next._1 <= acc.last._2) acc.init :+ (acc.last._1 -> math.max(acc.last._2, next._2))
        else acc :+ next
      }
    ranges = spans.map { (first, last) => Json.obj("firstLine" -> Json.fromInt(first + 1),
      "lastLine" -> Json.fromInt(last), "text" -> Json.fromString(lines.slice(first, last).mkString)) }
    descriptor = Json.obj("schema" -> Json.fromString(_bounded_source_schema), "path" -> Json.fromString(path),
      "blob" -> Json.fromString(blob), "lineCount" -> Json.fromInt(lines.size),
      "ranges" -> Json.fromValues(ranges), "complete" -> Json.fromBoolean(false)).noSpaces
  } yield File(path, descriptor)

  private def _source_text(blob: GitBlobContent): Option[String] =
    blob.text.filter(value => !value.contains('\u0000') && value.getBytes(UTF_8).toVector == blob.bytes)

  private def _fit(files: Vector[File], limit: Int): MaterialObservation = {
    val size = files.map(_.bytes.toLong).sum + files.size + 1L
    val complete = Option.when(size <= limit)(files.map(file => file.name -> file.content))
    MaterialObservation(complete, Some(size))
  }

  private def _split_at(lines: Vector[String], prefix: String): (Vector[String], Vector[Vector[String]]) = {
    val starts = lines.indices.filter(i => lines(i).startsWith(prefix)).toVector
    val chunks = starts.zip(starts.drop(1) :+ lines.size).map((start, end) => lines.slice(start, end))
    (lines.take(starts.headOption.getOrElse(lines.size)), chunks)
  }

  private def _lines(text: String): Vector[String] = {
    val parts = text.split("\n", -1).toVector
    parts.init.map(_ + "\n") ++ parts.lastOption.filter(_.nonEmpty)
  }

  private def _sequence[A](values: Vector[Option[A]]): Option[Vector[A]] =
    Option.when(values.forall(_.nonEmpty))(values.flatten)
}
