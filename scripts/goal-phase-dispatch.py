#!/usr/bin/env -S uv run --no-cache --managed-python --no-python-downloads --script
# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""Portable caller adapter without provider discovery or workflow commands.

prepare selects one exact agent launch or configured bounded review operation.
The caller retains the selected state and records the actual execution start
and result. dispatch also supports an injected agent launch callback. Neither
preparation nor dispatch probes a model. Retain state unchanged across resume.
CLI transitions can append bounded facts to the separate Codex opportunity log.
"""
import argparse
from contextlib import ExitStack
import copy
from datetime import datetime, timezone
from functools import wraps
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import stat
import subprocess
import sys

if (sys.implementation.name != 'cpython' or sys.version_info < (3, 12)
        or sys.version_info.releaselevel != 'final'):
    raise RuntimeError('ENVIRONMENT_PRECONDITION_ERROR: stable CPython >=3.12 is required; '
                       'use uv run --no-cache --managed-python --no-python-downloads --script')

import tomllib

SCHEMA = 'sm-workflow.caller-dispatch.v1'
DELIVERY_READ_ONLY = ('\n\nThis is DeliveryAcceptance of an already committed candidate. It is read-only; do not edit files. '
                      'Evaluate the actual conditions and return the issued typed result.')
DELIVERY_UNRESOLVED = (' If any condition remains unverified, return decision-needed with the exact affected condition '
                       'marked unsatisfied and explain the unresolved question. An accept must leave no unresolved questions.')
REVISION = 'standard-2026-11-01'
REVIEW_PACKAGE_MAX = 512 * 1024

REVIEW_RESULT_INSTRUCTIONS = (
    'Return GoalPhaseWorkResult JSON with outcome, summary and findings. Use accept only with empty findings '
    'and no blocking unresolved issues; repair requires findings; decision-needed identifies unresolved decisions. '
    'Apply the issued acceptance and instructions; report each applicable required condition in acceptance. '
    'For every relevant REVIEW issue, issueReport.dispositions must contain issueIdentity, disposition and rationale: '
    'RESOLVED, RECURRING or NOT_REVIEWED. RECURRING requires a unique 1-based findingOrdinal; other dispositions '
    'omit it. Report relevant non-REVIEW issues when needed to resolve them. Do not claim unobserved resolution. '
    'An accepting ReviewPhase may carry an original OPEN finding wholly within the actual adopted Phase deferral. '
    'Keep its NOT_REVIEWED disposition and unmet observations, and supply issueReport.deferredIssues with '
    '{issueIdentity,conditionIdentities} for each entirely covered issue. An uncertain, partial or required-scope '
    'finding remains blocking. '
    'Only an issued ReviewStep purposeRepair contract permits original-purpose repair findings: repairFindingSources '
    'is {sources:[...]} with one 1-based findingOrdinal per finding; required-condition uses conditionIdentity; '
    'step-purpose uses stepIdentity, rationale and affectedPaths. Cover every required failure. '
    'reviewObservations uses {items:[{identity,category,summary,rationale}]}. '
    'Only a ReviewStep repair whose sole remaining findings are terminal-LF corrections may use '
    'completionConditions {kind:"terminal-lf",paths:[...]}, one owned path per finding. '
    'Only ReviewPhase decision-needed with findings may propose planRevision {identity,revision,reason,plan}; '
    'a review may instead request dependencyProposal for a decision, never both proposals. '
    'Omit inapplicable optional fields instead of null, and identify evidence gaps.\n'
)


def compact_issues(value):
    value = copy.deepcopy(value)
    if value is None:
        return None
    if not isinstance(value, dict) or not isinstance(value.get('issues'), list):
        raise ValueError('Malformed issue context')
    for issue in value['issues']:
        summary = issue.get('summary')
        if isinstance(summary, str) and len(summary) > 1024:
            ref = alias(issue, 'evidenceReference', 'evidence_reference')
            if not isinstance(ref, str) or not ref:
                raise ValueError('Long issue diagnostic requires its retained evidence reference')
            issue['summary'] = '[Diagnostic retained at evidenceReference]'
    return value


def check_facts(checks):
    keys = ('identity', 'termination', 'exitCode', 'sbt')
    result = []
    for check in checks:
        if not isinstance(check, dict) or not isinstance(check.get('identity'), str) or not check['identity']:
            raise ValueError('Malformed issued check')
        result.append({k: copy.deepcopy(alias(check, k, 'exit_code') if k == 'exitCode' else check.get(k))
                       for k in keys})
    return result


def review_work_resource(original, request):
    reference = (original.get('reference') if original is not request else
                 alias(request, 'retainedWork', 'retained_work'))
    resource = reference.get('resource') if isinstance(reference, dict) else None
    if not isinstance(resource, str) or not resource.startswith('sm-workflow-work:'):
        raise ValueError('Supplied review requires the retained work Resource')
    return resource


def review_package(request, files, complete, completeness_source, max_bytes=REVIEW_PACKAGE_MAX):
    """Create the exact supplied review input; completeness is a caller attestation.

    The byte limit applies to the canonical UTF-8 package, independently of any
    provider token, output, capability or cost policy. No content is truncated.
    """
    original = request
    request = selected_request(request)
    if not isinstance(request, dict) or request.get('kind') != 'Request':
        raise ValueError('An actual issued review Request is required')
    work = request.get('work')
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    if not isinstance(work, dict) or work.get('kind') not in ('ReviewStep', 'ReviewPhase') or not isinstance(issued, dict):
        raise ValueError('Supplied package requires issued review work')
    result_type = alias(request, 'resultType', 'result_type')
    if (result_type != 'GoalPhaseWorkResult' or
            alias(issued, 'resultType', 'result_type') != result_type):
        raise ValueError('Supplied review requires the actual issued result type')
    requirement = alias(issued, 'executionRequirement', 'execution_requirement') or {}
    if not isinstance(requirement, dict):
        raise ValueError('Malformed review execution requirement')
    disposition = requirement.get('disposition', {})
    if (not isinstance(disposition, dict) or disposition.get('placement') != 'DELEGATED' or disposition.get('independence') != 'REQUIRED'
            or not alias(disposition, 'originContextIdentity', 'origin_context_identity')
            or not alias(issued, 'continuationId', 'continuation_id')):
        raise ValueError('Supplied review requires a distinct delegated independent continuation')
    candidate, review = work.get('candidate'), work.get('review')
    if (not isinstance(candidate, dict) or not all(isinstance(candidate.get(k), str) and candidate[k] for k in ('head', 'tree'))
            or not isinstance(review, dict) or not isinstance(review.get('diff'), str) or not review['diff']
            or not isinstance(review.get('checks'), list) or not review['checks']):
        raise ValueError('Issued review must contain the actual candidate, diff and checks')
    if not isinstance(max_bytes, int) or isinstance(max_bytes, bool) or not 0 < max_bytes <= REVIEW_PACKAGE_MAX:
        raise ValueError('Package limit must be between 1 and 512 KiB')
    if complete is not True or not isinstance(completeness_source, str) or not completeness_source.strip():
        return dict(status='DECLINED', reason='completeness-unconfirmed')
    if (not isinstance(files, list) or not files or any(
            not isinstance(f, dict) or set(f) != {'name', 'content'} or
            not isinstance(f['name'], str) or not f['name'].strip() or
            not isinstance(f['content'], str) for f in files)
            or len({f['name'] for f in files}) != len(files)):
        return dict(status='DECLINED', reason='missing-or-ambiguous-supplied-files')
    receipt = alias(work, 'checksReceipt', 'checks_receipt')
    if not isinstance(receipt, str) or not receipt:
        raise ValueError('Issued checks require retained receipt reference')
    plan = alias(work, 'selectedPlan', 'selected_plan') or {}
    context = issued.get('context') or {}
    contract = dict(selectedPlan=alias(work, 'selectedPlan', 'selected_plan'), stepIdentity=alias(work, 'stepIdentity', 'step_identity'),
                    effectiveAcceptance=alias(plan, 'effectiveAcceptance', 'effective_acceptance'),
                    acceptance=plan.get('acceptance'), purposeRepair=alias(work, 'purposeRepair', 'purpose_repair'),
                    issues=compact_issues(work.get('issues')), repairDirective=alias(work, 'repairDirective', 'repair_directive'),
                    releaseRepairContract=alias(work, 'releaseRepairContract', 'release_repair_contract'),
                    instructions=context.get('summary'), requiredFacts=alias(context, 'requiredFacts', 'required_facts'),
                    completion=issued.get('completion'), evidence=issued.get('evidence'))
    application = issued_strategy_application(request)
    if application is not None:
        contract['strategyApplication'] = application
    review_context = dict(metadata=review.get('metadata', []),
                          priorReviews=alias(review, 'priorReviews', 'prior_reviews') or [],
                          dependencyValidations=alias(review, 'dependencyValidations', 'dependency_validations') or [],
                          triageJudgment=alias(review, 'triageJudgment', 'triage_judgment'),
                          qualification=review.get('qualification'))
    packet = dict(schema='sm-workflow.supplied-review.v1',
                  workResource=review_work_resource(original, request),
                  continuationId=alias(issued, 'continuationId', 'continuation_id'),
                  resultType=result_type,
                  kind=work['kind'], purpose=work.get('purpose'),
                  candidate={k: candidate[k] for k in ('head', 'tree')},
                  contract=contract, reviewContext=review_context, checksReceipt=receipt,
                  review=dict(diff=review['diff'], checks=check_facts(review['checks']),
                              changedPaths=copy.deepcopy(alias(review, 'changedPaths', 'changed_paths'))),
                  files=copy.deepcopy(files), completenessSource=completeness_source)
    encoded = json.dumps(packet, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')
    if len(encoded) > max_bytes:
        return dict(status='DECLINED', reason='package-too-large', bytes=len(encoded), limit=max_bytes)
    return dict(status='READY', packet=packet, bytes=len(encoded), limit=max_bytes)


def assemble_review_package(request, repository, paths, excluded, complete, completeness_source,
                            max_bytes=REVIEW_PACKAGE_MAX):
    """Read explicit regular files from the issued Git candidate, never the worktree.

    Provenance and exclusions are local evidence, outside the v1 provider packet.
    Completeness remains an explicit caller judgment, not an inferred guarantee.
    """
    if complete is not True or not isinstance(completeness_source, str) or not completeness_source.strip():
        return dict(status='DECLINED', reason='completeness-unconfirmed')
    def valid_path(path):
        return (isinstance(path, str) and path and not path.startswith('/') and
                '\\' not in path and ':' not in path and not any(ord(c) < 32 or ord(c) == 127 for c in path) and
                all(part not in ('', '.', '..') for part in path.split('/')))
    if (not isinstance(paths, list) or not paths or len(paths) > 128 or not all(valid_path(p) for p in paths)
            or len(set(paths)) != len(paths) or not isinstance(excluded, list)
            or len(excluded) > 128
            or any(not isinstance(e, dict) or set(e) != {'name', 'reason'} or
                   not valid_path(e['name']) or not isinstance(e['reason'], str) or not e['reason'].strip()
                   for e in excluded) or len({e['name'] for e in excluded}) != len(excluded)
            or set(paths) & {e['name'] for e in excluded}):
        return dict(status='DECLINED', reason='invalid-resource-inventory')
    if not isinstance(max_bytes, int) or isinstance(max_bytes, bool) or not 0 < max_bytes <= REVIEW_PACKAGE_MAX:
        raise ValueError('Package limit must be between 1 and 512 KiB')
    selected = selected_request(request)
    candidate = selected.get('work', {}).get('candidate', {})
    head, tree = candidate.get('head'), candidate.get('tree')
    if not all(isinstance(x, str) and re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', x) for x in (head, tree)):
        return dict(status='DECLINED', reason='candidate-identity-unavailable')
    def git(*args):
        env = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
        env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull, GIT_OPTIONAL_LOCKS='0',
                   GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1')
        return subprocess.run(['git', '--literal-pathspecs', '-C', str(repository), *args],
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True, timeout=10, env=env).stdout
    try:
        if Path(git('rev-parse', '--show-toplevel').decode('utf-8').strip()).resolve() != Path(repository).resolve():
            return dict(status='DECLINED', reason='repository-root-mismatch')
        if git('cat-file', '-t', head).strip() != b'commit' or git('cat-file', '-t', tree).strip() != b'tree':
            return dict(status='DECLINED', reason='candidate-object-mismatch')
        files, provenance, total = [], [], 0
        for path in sorted(paths):
            entry = git('ls-tree', '-z', tree, '--', path)
            match = re.fullmatch(rb'(100644|100755) blob ([0-9a-f]{40}|[0-9a-f]{64})\t([^\x00]+)\x00', entry)
            if not match or match.group(3) != path.encode('utf-8'):
                return dict(status='DECLINED', reason='candidate-file-unavailable', path=path)
            blob = match.group(2).decode('ascii')
            size = int(git('cat-file', '-s', blob).strip())
            total += size
            if total > max_bytes:
                return dict(status='DECLINED', reason='files-too-large', limit=max_bytes)
            content = git('cat-file', 'blob', blob)
            if len(content) != size:
                return dict(status='DECLINED', reason='candidate-file-unavailable', path=path)
            files.append(dict(name=path, content=content.decode('utf-8')))
            provenance.append(dict(name=path, blob=blob, bytes=size, sha256=hashlib.sha256(content).hexdigest()))
    except (OSError, subprocess.SubprocessError, UnicodeError, ValueError):
        return dict(status='DECLINED', reason='candidate-read-failed')
    package = review_package(request, files, complete, completeness_source, max_bytes)
    if package['status'] != 'READY':
        return package
    return dict(status='READY', suppliedReview=package,
                provenance=dict(candidate=dict(head=head, tree=tree), files=provenance,
                                excluded=sorted(copy.deepcopy(excluded), key=lambda e: e['name']),
                                completenessSource=completeness_source),
                estimate=dict(packageBytes=package['bytes'], tokenEstimate=package['bytes'],
                              tokenEstimateBasis='one token per UTF-8 byte heuristic; model tokenizer unverified'))


def alias(value, camel, snake):
    if camel in value and snake in value and value[camel] != value[snake]:
        raise ValueError('Contradictory aliases: ' + camel)
    return value.get(camel, value.get(snake))


def fix_boundary_normalized(value):
    """Normalize only the known public Record names in a FIX source capture."""
    names = {'index_tree': 'indexTree', 'dirty_contents': 'dirtyContents', 'renamed_from': 'renamedFrom',
             'byte_count': 'byteCount', 'tracking_tip': 'trackingTip', 'merge_base': 'mergeBase',
             'local_ahead': 'localAhead', 'remote_ahead': 'remoteAhead'}
    if isinstance(value, list):
        return [fix_boundary_normalized(item) for item in value]
    if not isinstance(value, dict):
        return value
    result = {}
    for key, item in value.items():
        canonical = names.get(key, key)
        converted = fix_boundary_normalized(item)
        if canonical in result and result[canonical] != converted:
            raise ValueError('Contradictory FIX workspace aliases: ' + canonical)
        result[canonical] = converted
    return result


def selected_request(value):
    """Read the exact Request selected by an explicit native detail response.

    No provider call or workflow command is added to the dispatch adapter.
    """
    if not isinstance(value, dict) or 'availability' not in value or 'response' not in value:
        return value
    reference, request = value.get('reference'), value.get('response')
    if value.get('availability') != 'available' or not isinstance(reference, dict) or not isinstance(request, dict):
        raise ValueError('Selected native work detail is unavailable')
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    if (request.get('kind') != 'Request' or not isinstance(issued, dict)
            or alias(reference, 'schemaVersion', 'schema_version') != 'sm-workflow.retained-work-reference.v1'
            or alias(request, 'submitSessionId', 'submit_session_id') != alias(reference, 'sessionId', 'session_id')
            or alias(issued, 'continuationId', 'continuation_id') != reference.get('identity')
            or alias(issued, 'expectedRevision', 'expected_revision') != reference.get('revision')):
        raise ValueError('Selected native detail crosses its issued identity, revision or Session')
    return request


def issued_strategy_application(request):
    """Consume the saved typed application, never infer a design from prose.

    Legacy work has no application. New native v9 work is checked on issuance
    and readback by the runtime; this adapter checks its public projection and
    preserves the exact application in the actual bounded launch message.
    """
    request = selected_request(request)
    issued = alias(request, 'issuedWorkContext', 'issued_work_context') or {}
    context = issued.get('context') or {}
    strategy = alias(context, 'strategyContext', 'strategy_context') or {}
    if 'application' not in strategy:
        return None
    raw = strategy['application']
    fields = {'schema': 'schema', 'session': 'session', 'planIdentity': 'plan_identity',
              'planRevision': 'plan_revision', 'workKind': 'work_kind', 'step': 'step',
              'generation': 'generation', 'candidate': 'candidate', 'phaseReference': 'phase_reference',
              'stepReferences': 'step_references', 'mandatoryChecks': 'mandatory_checks',
              'instructions': 'instructions', 'digest': 'digest'}
    if not isinstance(raw, dict) or any(k not in set(fields) | set(fields.values()) for k in raw):
        raise ValueError('Malformed adopted strategy application')
    value = {key: alias(raw, key, snake) for key, snake in fields.items() if key in raw or snake in raw}
    work = request.get('work') or {}
    plan = alias(work, 'selectedPlan', 'selected_plan') or {}
    step = alias(work, 'stepIdentity', 'step_identity')
    selected = [s for s in plan.get('steps', []) if s.get('identity') == step] if step is not None else []
    checks = selected[0].get('checks') if len(selected) == 1 else alias(plan, 'phaseChecks', 'phase_checks')
    candidate = work.get('candidate')
    if candidate is None:
        failure = alias(work, 'checkFailure', 'check_failure') or {}
        candidate = (failure.get('validation') or {}).get('candidate')
    if candidate is None:
        completed = work.get('completed') or []
        commit = completed[-1].get('commit', {}) if completed else {}
        candidate = ({'head': commit.get('identity'), 'tree': commit.get('tree')} if completed else
                     alias(work, 'originalBase', 'original_base'))
    instructions = value.get('instructions')
    references = value.get('stepReferences')
    def text(v):
        return isinstance(v, str) and bool(v.strip())
    if (set(value) != set(fields) - ({'step'} if step is None else set()) or
            value.get('schema') != 'sm-workflow.strategy-application.v1' or
            value.get('session') != alias(strategy, 'session', 'session') or
            value.get('planIdentity') != plan.get('identity') or value.get('planRevision') != plan.get('revision') or
            value.get('workKind') != work.get('kind') or value.get('step') != step or
            value.get('generation') != strategy.get('generation') or value.get('candidate') != candidate or
            value.get('mandatoryChecks') != checks or not checks or
            not text(value.get('phaseReference')) or not isinstance(references, list) or
            not all(text(r) for r in references) or len(set(references)) != len(references) or
            not isinstance(instructions, list) or not instructions or
            any(not isinstance(i, dict) or set(i) != {'identity', 'text'} or
                not text(i['identity']) or not text(i['text']) for i in instructions) or
            len({i['identity'] for i in instructions}) != len(instructions) or
            instructions[-1]['identity'] != 'strategy-safeguards'):
        raise ValueError('Adopted strategy application is missing or stale for the issued work')
    unsigned = dict(value, digest='')
    digest = hashlib.sha256(json.dumps(unsigned, ensure_ascii=False, sort_keys=True,
                                      separators=(',', ':')).encode('utf-8')).hexdigest()
    if value.get('digest') != digest:
        raise ValueError('Adopted strategy instructions differ from their captured digest')
    return value


def issued_task_specification(request):
    """Validate an owner-issued bounded specification against its actual native work."""
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    context = issued.get('context') if isinstance(issued, dict) else None
    if context is None:
        return None
    if not isinstance(context, dict):
        raise ValueError('Malformed issued work context')
    present = 'taskSpecification' in context or 'task_specification' in context
    if not present:
        return None
    specification = alias(context, 'taskSpecification', 'task_specification')
    def text(value):
        return (isinstance(value, str) and 0 < len(value) <= 4096 and value == value.strip()
                and not any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in value))
    def texts(value, nonempty=False):
        return isinstance(value, list) and len(value) <= 128 and (not nonempty or bool(value)) and all(text(v) for v in value)
    if not isinstance(specification, dict):
        raise ValueError('Malformed issued task specification')
    work = request.get('work')
    candidate = specification.get('candidate')
    if not isinstance(work, dict) or not isinstance(candidate, dict) or set(candidate) != {'head', 'tree'} or not all(text(candidate.get(k)) for k in ('head', 'tree')):
        raise ValueError('Issued task specification candidate differs from actual work')
    plan = alias(work, 'selectedPlan', 'selected_plan')
    step_id = alias(work, 'stepIdentity', 'step_identity')
    if not isinstance(plan, dict):
        raise ValueError('Issued task specification requires the actual selected plan')
    if step_id is None:
        checks = alias(plan, 'phaseChecks', 'phase_checks')
    else:
        steps = plan.get('steps')
        matches = [step for step in steps if isinstance(step, dict) and step.get('identity') == step_id] if isinstance(steps, list) else []
        if len(matches) != 1:
            raise ValueError('Issued task specification requires the exact plan step')
        checks = matches[0].get('checks')
    actual = work.get('candidate')
    if actual is None and work.get('kind') == 'RepairStep' and step_id is not None:
        failure = alias(work, 'checkFailure', 'check_failure')
        validation = failure.get('validation') if isinstance(failure, dict) else None
        if isinstance(validation, dict) and alias(validation, 'scopeIdentity', 'scope_identity') == step_id:
            actual = validation.get('candidate')
    if not isinstance(actual, dict) or actual != candidate:
        raise ValueError('Issued task specification candidate differs from actual work')
    mandatory = alias(specification, 'mandatoryValidation', 'mandatory_validation')
    if not texts(checks, True) or mandatory != checks:
        raise ValueError('Issued task specification must retain ordered mandatory checks')
    directive = specification.get('directive')
    if not isinstance(directive, dict):
        raise ValueError('Malformed issued task directive')
    for key in ('identity', 'version', 'provenance'):
        if not text(directive.get(key)):
            raise ValueError('Issued task directive lacks identity or provenance')
    if not text(alias(directive, 'repairStrategy', 'repair_strategy')):
        raise ValueError('Issued task directive requires a repair strategy')
    for camel, snake in (('reviewViewpoints', 'review_viewpoints'), ('executionInstructions', 'execution_instructions'),
                          ('decomposition', 'decomposition'), ('requiredContext', 'required_context'),
                          ('expectedOutputs', 'expected_outputs'), ('validationConditions', 'validation_conditions'),
                          ('requiredCapabilities', 'required_capabilities')):
        if not texts(alias(directive, camel, snake), camel == 'validationConditions'):
            raise ValueError('Malformed or unbounded issued task directive')
    applicability = directive.get('applicability')
    if (not isinstance(applicability, dict) or not all(text(alias(applicability, a, b)) for a, b in
            (('diagnostic', 'diagnostic'), ('semanticContext', 'semantic_context'), ('projectPolicy', 'project_policy'), ('toolVersion', 'tool_version')))
            or not texts(applicability.get('evidence'), True)):
        raise ValueError('Malformed issued task applicability')
    if specification.get('origin') not in ('template', 'ai-designed', 'prepared'):
        raise ValueError('Unknown issued task provenance')
    evidence = alias(specification, 'applicabilityEvidence', 'applicability_evidence')
    if not texts(evidence, True) or evidence != applicability.get('evidence') or not texts(specification.get('uncertainty')):
        raise ValueError('Malformed issued task evidence')
    model = alias(specification, 'selectedModel', 'selected_model')
    entitlement = specification.get('entitlement')
    if specification['origin'] == 'ai-designed':
        if not text(model) or not text(entitlement):
            raise ValueError('AI-designed task requires its observed design attribution')
    elif model is not None or entitlement is not None:
        raise ValueError('Non-AI task cannot claim a design model or entitlement')
    for camel, snake in (('templateReference', 'template_reference'),
                         ('templateQualificationReference', 'template_qualification_reference')):
        value = alias(specification, camel, snake)
        if value is not None and not text(value):
            raise ValueError('Malformed issued template reference')
    executor = specification.get('executor')
    if (not isinstance(executor, dict) or not all(text(executor.get(k)) for k in ('model', 'family', 'reference'))
            or executor['family'] not in ('Terra', 'Sol')):
        raise ValueError('Issued task specification requires a bound concrete executor')
    return copy.deepcopy(specification)


def task_candidates(state):
    candidates = state['policy']['candidates']
    decision = state.get('runtimeDecision')
    if decision is not None:
        candidates = [decision['role']]
    specification = issued_task_specification(state['request'])
    if specification is None:
        return candidates
    model = specification['executor']['model']
    matching = [candidate for candidate in candidates
                if concrete_assignment(state['mapping'], decision, candidate)['model'] == model]
    if not matching:
        raise ValueError('Issued executor is absent from the captured finite policy')
    return matching


def concrete_assignment(mapping, decision, candidate):
    if decision is not None and candidate == decision['role']:
        preference = codex_launch_preference(decision)
        if (decision.get('source') == 'textus-ai' and
                (alias(decision, 'roleResolution', 'role_resolution') == 'resolved-role' or
                 (alias(decision, 'roleResolution', 'role_resolution') is None and
                  decision.get('reason') == 'Textus AI resolved the issued Codex role'))):
            return {key: decision[key] for key in ('model', 'effort')}
        if preference is not None:
            return preference
        if decision.get('source') == 'textus-ai':
            return {key: decision[key] for key in ('model', 'effort')}
    return mapping['assignments'][candidate]


def codex_launch_preference(decision):
    preference = alias(decision, 'codexLaunch', 'codex_launch')
    if preference is None:
        return None
    if not isinstance(preference, dict) or set(preference) != {'model', 'effort'}:
        raise ValueError('Invalid retained Codex launch preference')
    concrete = {}
    for key, field in preference.items():
        if not isinstance(field, dict) or set(field) - {'source', 'value'}:
            raise ValueError('Invalid retained Codex launch field')
        value, source = field.get('value'), field.get('source')
        if source == 'inherited' and 'value' not in field:
            concrete[key] = None
        elif (source in ('work', 'host') and isinstance(value, str) and value != 'unknown'
              and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._:-]{0,127}', value)):
            concrete[key] = value
        else:
            raise ValueError('Invalid retained Codex launch field value or source')
    return concrete


def validate_family_selection(decision):
    if 'familySelection' not in decision and 'family_selection' not in decision:
        return
    selection = alias(decision, 'familySelection', 'family_selection')
    capability = selection.get('capability') if isinstance(selection, dict) else None
    families = {'mechanical': 'luna', 'small': 'terra', 'ordinary': 'terra',
                'sol-medium': 'sol', 'difficult': 'sol', 'hardest': 'sol'}
    expected_keys = {'capability', 'family', 'source', 'revision', 'availability'}
    expected_family = families.get(decision['role'])
    if capability == 'textus-ai.codex-assignment-resolution.v2':
        if 'selectionKind' in selection and 'selection_kind' in selection:
            raise ValueError('Duplicate model-family selection kind aliases')
        expected_keys.add('selectionKind' if 'selectionKind' in selection else 'selection_kind')
        families = dict(families, **{'sol-medium': 'terra', 'difficult': 'terra'})
        kind = alias(selection, 'selectionKind', 'selection_kind')
        expected_family = (families.get(decision['role']) if kind == 'role' else
                           selection.get('family') if kind == 'explicit' and
                           selection.get('family') in ('sol', 'astra', 'terra', 'luna') else None)
    if (not isinstance(selection, dict) or
            set(selection) != expected_keys or
            capability not in ('textus-ai.codex-model-family-resolution.v1',
                               'textus-ai.codex-assignment-resolution.v2') or
            expected_family is None or selection['family'] != expected_family or
            selection['source'] not in ('home-conf', 'home-json', 'packaged') or
            not isinstance(selection['revision'], str) or
            not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._:-]{0,127}', selection['revision']) or
            selection['availability'] not in ('available', 'unknown')):
        raise ValueError('Invalid retained model-family evidence')


def pinned_review_references(original, repository, retained_resource=None):
    """Verify locally accessible Git objects before a reference-only handoff."""
    request = selected_request(original)
    work = request.get('work', {})
    candidate = work.get('candidate', {})
    head, tree = candidate.get('head'), candidate.get('tree')
    if not all(isinstance(value, str) and re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', value)
               for value in (head, tree)):
        raise ValueError('Review requires pinned base and candidate objects')
    env = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull, GIT_OPTIONAL_LOCKS='0',
               GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1')
    try:
        for identity, kind in ((head, 'commit'), (tree, 'tree')):
            result = subprocess.run(['git', '-C', repository, 'cat-file', '-t', identity],
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True, timeout=10, env=env)
            if result.stdout.strip().decode('ascii') != kind:
                raise ValueError('Review reference has the wrong object type')
    except (OSError, subprocess.SubprocessError, UnicodeError) as error:
        raise ValueError('Pinned review references are inaccessible') from error
    return {'baseCommit': head, 'candidateTree': tree,
            'workResource': retained_resource or review_work_resource(original, request)}


def bounded_scope_pins(request, work, issued, scope, repository):
    """Bind a bounded Task to the scope exposed by its native WorkOrder owner."""
    state = work.get('state')
    task_input = state.get('input') if isinstance(state, dict) else None
    ctx = issued.get('context')
    captured = alias(ctx, 'operatingProfile', 'operating_profile') if isinstance(ctx, dict) else None
    if not isinstance(task_input, dict) or not isinstance(captured, dict):
        raise ValueError('Bounded Task scope requires its exact issued input and context')
    profile = alias(work, 'operatingProfile', 'operating_profile')
    if (any(alias(profile, camel, snake) != alias(captured, camel, snake) for camel, snake in (
            ('dispatchDecision', 'dispatch_decision'), ('mappingRevision', 'mapping_revision')))
            or profile.get('dispatch') != captured.get('dispatch')
            or profile.get('selection') != captured.get('selection')):
        raise ValueError('Bounded Task dispatch differs from its issued context')
    if any(key in captured for key in ('workScope', 'work_scope')) and alias(captured, 'workScope', 'work_scope') != scope:
        raise ValueError('Bounded Task scope differs from its issued context')
    if fix_boundary_normalized(alias(profile, 'fixWorkspace', 'fix_workspace')) != fix_boundary_normalized(alias(captured, 'fixWorkspace', 'fix_workspace')):
        raise ValueError('FIX workspace differs from its issued context')
    # A previously issued row can expose a scope on its detail only. Its old
    # issued context remains unchanged and must still select the same route.
    result = alias(request, 'resultType', 'result_type')
    session = alias(issued, 'runId', 'run_id')
    revision = alias(issued, 'expectedRevision', 'expected_revision')
    source_revision = alias(work, 'sourceRevision', 'source_revision')
    continuation = alias(issued, 'continuationId', 'continuation_id')
    kind = work.get('kind')
    scope_kind = {'Implement': 'implementation', 'Repair': 'Repair', 'Review': 'Review',
                  'DeliveryAcceptance': 'independent-review'}.get(kind)
    finish = alias(issued, 'completionOperation', 'completion_operation')
    delegation = task_input.get('delegation')
    delegate = result == 'DelegateTaskWorkResult'
    standalone = result == 'StandaloneFixWorkResult'
    if (result not in ('GoalTaskWorkResult', 'DelegateTaskWorkResult', 'StandaloneFixWorkResult') or
            result != alias(issued, 'resultType', 'result_type') or
            not isinstance(finish, dict) or finish.get('operation') != 'submit' + result or
            (standalone and (task_input.get('task') is not None or kind not in ('Repair', 'Review'))) or
            (not standalone and not isinstance(task_input.get('task'), dict)) or
            (delegate and (not isinstance(delegation, dict) or delegation.get('role') != 'destination')) or
            (not delegate and delegation is not None) or
            not isinstance(session, str) or not session or
            work.get('session') != session or alias(request, 'submitSessionId', 'submit_session_id') != session or
            not isinstance(revision, str) or not re.fullmatch(r'[1-9][0-9]{0,18}', revision) or
            not isinstance(source_revision, str) or not re.fullmatch(r'[1-9][0-9]{0,18}', source_revision) or
            int(source_revision) + 1 != int(revision) or continuation != f'{session}:standalone:{revision}' or
            scope_kind is None or state.get('stage') != kind):
        raise ValueError('Bounded Task scope crosses its issued Session, continuation or result contract')
    root = alias(work, 'dispatchRoot', 'dispatch_root')
    base, tree = scope.get('base'), scope.get('candidate')
    paths = alias(task_input, 'ownedPaths', 'owned_paths')
    candidate = state.get('candidate')
    references = alias(task_input, 'sourceReferences', 'source_references')
    conditions = task_input.get('conditions')
    if candidate is None:
        candidate_matches = tree is None
    elif (not isinstance(candidate, dict) or
          not all(isinstance(candidate.get(key), str) and re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', candidate[key])
                  for key in ('head', 'tree'))):
        candidate_matches = False
    elif candidate['head'] == base:
        candidate_matches = tree == candidate['tree']
    else:
        # A resumed Repair pins the live base. The previous candidate remains
        # in the task state as evidence, outside the current working scope.
        candidate_matches = kind == 'Repair' and tree is None
    if (not isinstance(root, str) or not Path(root).is_absolute() or str(Path(root).resolve()) != repository or
            not isinstance(paths, list) or not paths or
            any(not isinstance(p, str) or not p.strip() or p.startswith('/') or '\\' in p or
                any(piece in ('', '.', '..', '.git') for piece in p.split('/')) or any(ord(c) < 32 or ord(c) == 127 for c in p)
                for p in paths) or len(set(paths)) != len(paths) or
            not isinstance(references, list) or not references or
            any(not isinstance(ref, dict) or not all(isinstance(ref.get(k), str) and ref[k]
                for k in ('identity', 'revision')) for ref in references) or
            not isinstance(conditions, list) or not all(isinstance(c, str) and c for c in conditions) or
            not isinstance(task_input.get('objective'), str) or not task_input['objective'].strip() or
            scope.get('identity') != continuation or scope.get('kind') != scope_kind or
            scope.get('purpose') != task_input['objective'] or alias(scope, 'resultType', 'result_type') != result or
            alias(scope, 'requiredPaths', 'required_paths') != paths or scope.get('acceptance') != conditions or
            scope.get('evidence') != [ref['identity'] + '@' + ref['revision'] for ref in references] or
            not candidate_matches):
        raise ValueError('Bounded Task scope is incomplete or crosses its admitted workspace or inputs')
    return base, tree, paths


def pinned_scope_references(original, scope, repository, retained_resource=None, require_current=False):
    request = selected_request(original)
    work = request.get('work', {})
    issued = alias(request, 'issuedWorkContext', 'issued_work_context') or {}
    bounded = work.get('kind') in ('Implement', 'Repair', 'Review', 'DeliveryAcceptance')
    if bounded:
        base, tree, paths = bounded_scope_pins(request, work, issued, scope, repository)
    else:
        base, tree, paths = phase_scope_pins(work, issued, scope)
    if (not isinstance(base, str) or not re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', base) or
            (tree is not None and (not isinstance(tree, str) or not re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', tree)))):
        raise ValueError('Runtime work scope requires exact Git object identities')
    env = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull, GIT_OPTIONAL_LOCKS='0',
               GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1')
    def read_git(*arguments):
        return subprocess.run(['git', '-C', repository, *arguments],
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True, timeout=10, env=env).stdout
    try:
        if bounded:
            root = read_git('rev-parse', '--show-toplevel').decode().rstrip('\n')
            if str(Path(root).resolve()) != repository:
                raise ValueError('Bounded Task repository must be its admitted Git root')
            if require_current:
                if alias(request, 'resultType', 'result_type') == 'StandaloneFixWorkResult':
                    profile = alias(work, 'operatingProfile', 'operating_profile')
                    boundary = alias(profile, 'fixWorkspace', 'fix_workspace')
                    if (not isinstance(boundary, dict) or set(boundary) not in ({'branch', 'indexTree', 'source'}, {'branch', 'index_tree', 'source'}) or
                            not isinstance(boundary.get('branch'), str) or not boundary['branch'] or
                            not isinstance(alias(boundary, 'indexTree', 'index_tree'), str) or
                            not re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', alias(boundary, 'indexTree', 'index_tree'))):
                        raise ValueError('FIX requires its retained branch and index boundary')
                    if read_git('branch', '--show-current').decode().strip() != boundary['branch']:
                        raise ValueError('FIX workspace branch differs from its issued source')
                    if subprocess.run(['git', '-C', repository, 'diff-index', '--cached', '--quiet',
                                       alias(boundary, 'indexTree', 'index_tree'), '--'], env=env, timeout=10).returncode != 0:
                        raise ValueError('FIX workspace index differs from its issued source')
                    entries = read_git('status', '--porcelain=v1', '-z', '--untracked-files=all').split(b'\0')
                    position = 0
                    actual_dirty = []
                    while position < len(entries) and entries[position]:
                        entry = entries[position]
                        if len(entry) < 4 or entry[2:3] != b' ':
                            raise ValueError('Invalid FIX workspace status')
                        changed = [entry[3:].decode('utf-8')]
                        position += 1
                        if b'R' in entry[:2] or b'C' in entry[:2]:
                            if position >= len(entries) or not entries[position]:
                                raise ValueError('Invalid FIX rename status')
                            changed.append(entries[position].decode('utf-8'))
                            position += 1
                        actual_dirty.append({'index': chr(entry[0]), 'worktree': chr(entry[1]), 'path': changed[0],
                                             'renamedFrom': changed[1] if len(changed) > 1 else None})
                    source = boundary.get('source')
                    retained_dirty = source.get('dirty') if isinstance(source, dict) else None
                    contents = alias(source, 'dirtyContents', 'dirty_contents') if isinstance(source, dict) else None
                    if not isinstance(retained_dirty, list) or not isinstance(contents, list):
                        raise ValueError('FIX workspace status differs from its retained source')
                    retained_dirty = [dict(index=item.get('index'), worktree=item.get('worktree'), path=item.get('path'),
                                           renamedFrom=alias(item, 'renamedFrom', 'renamed_from'))
                                      for item in retained_dirty if isinstance(item, dict)]
                    if sorted(retained_dirty, key=lambda item: str(item['path'])) != sorted(actual_dirty, key=lambda item: item['path']):
                        raise ValueError('FIX workspace status differs from its retained source')
                    if (len(contents) != len(actual_dirty) or
                            [v.get('path') for v in contents if isinstance(v, dict)] != sorted(d['path'] for d in actual_dirty)):
                        raise ValueError('FIX workspace content inventory differs from its retained source')
                    for content in contents:
                        path = content['path']
                        size, digest = alias(content, 'byteCount', 'byte_count'), content.get('sha256')
                        target = Path(repository) / path
                        if any((Path(repository) / Path(*Path(path).parts[:n])).is_symlink()
                               for n in range(1, len(Path(path).parts) + 1)):
                            raise ValueError('FIX source contains a symbolic link')
                        if size is None and digest is None:
                            if target.exists():
                                raise ValueError('FIX deleted source reappeared')
                            continue
                        if (not isinstance(size, int) or isinstance(size, bool) or size < 0 or size > 16 * 1024 * 1024 or
                                not isinstance(digest, str) or not re.fullmatch(r'[0-9a-f]{64}', digest)):
                            raise ValueError('FIX source byte evidence is invalid or exceeds the adapter limit')
                        with target.open('rb') as stream:
                            data = stream.read(size + 1)
                        if len(data) != size or hashlib.sha256(data).hexdigest() != digest:
                            raise ValueError('FIX source bytes differ from its retained source')
                commit = work['state'].get('commit')
                expected_head = base
                if work['kind'] == 'DeliveryAcceptance' and isinstance(commit, dict):
                    if commit.get('parent') != base or commit.get('tree') != tree:
                        raise ValueError('Bounded delivery commit differs from its checked candidate')
                    expected_head = commit.get('identity')
                if read_git('rev-parse', '--verify', 'HEAD').decode().strip() != expected_head:
                    raise ValueError('Bounded Task workspace HEAD differs from its issued source')
        for identity, kind in [(base, 'commit')] + ([(tree, 'tree')] if tree else []):
            if read_git('cat-file', '-t', identity).strip().decode('ascii') != kind:
                raise ValueError('Work reference has the wrong object type')
    except (OSError, subprocess.SubprocessError, UnicodeError) as error:
        raise ValueError('Pinned work references are inaccessible') from error
    return {'baseCommit': base, 'candidateTree': tree, 'requiredPaths': copy.deepcopy(paths),
            'workResource': retained_resource or review_work_resource(original, request)}


def phase_scope_pins(work, issued, scope):
    base = scope.get('base')
    tree = scope.get('candidate')
    paths = alias(scope, 'requiredPaths', 'required_paths')
    original_base = alias(work, 'originalBase', 'original_base') or {}
    candidate = work.get('candidate') or {}
    plan = alias(work, 'selectedPlan', 'selected_plan') or {}
    step_id = alias(work, 'stepIdentity', 'step_identity')
    plan_steps = plan.get('steps', [])
    steps = [s for s in plan_steps if s.get('identity') == step_id]
    release = (work.get('kind') == 'RepairStep' and step_id is None and
               [step.get('step') for step in work.get('completed', [])] ==
               [step.get('identity') for step in plan_steps])
    if release:
        owned = [alias(step, 'ownedPaths', 'owned_paths') for step in plan_steps]
        if not all(isinstance(paths, list) and all(isinstance(path, str) and path for path in paths)
                   for paths in owned):
            raise ValueError('Release work scope has invalid owned paths')
        actual_paths = list(dict.fromkeys(path for paths in owned for path in paths))
    else:
        actual_paths = alias(steps[0], 'ownedPaths', 'owned_paths') if len(steps) == 1 else []
    if (scope.get('identity') != alias(issued, 'continuationId', 'continuation_id') or
            scope.get('kind') != work.get('kind') or scope.get('purpose') != work.get('purpose') or
            original_base.get('head') != base or candidate.get('tree') != tree or paths != actual_paths or
            not isinstance(paths, list) or not all(isinstance(p, str) and p for p in paths) or
            not isinstance(scope.get('acceptance'), list) or not isinstance(scope.get('evidence'), list) or
            not alias(scope, 'resultType', 'result_type')):
        raise ValueError('Runtime work scope is incomplete or crosses the issued assignment')
    return base, tree, paths


def prepare(request, mapping, capabilities, root=None, repository=None, request_artifact=None, supplied_review=None,
            bounded_api=None, retained_api_attempt=None, supplied_review_path=None):
    """Capabilities are caller-exposed facts, not guessed from this table."""
    original = request
    request = selected_request(request)
    issued = request.get('issued_work_context', request.get('issuedWorkContext'))
    if request.get('kind') != 'Request' or not isinstance(issued, dict):
        raise ValueError('An actual issued Request is required')
    work = request.get('work')
    if not isinstance(work, dict):
        raise ValueError('Compact control requires one explicit read-work/detail read before semantic dispatch')
    capture = alias(work, 'operatingProfile', 'operating_profile')
    if not capture or not capture.get('dispatch'):
        raise ValueError('No retained new dispatch policy; use the original legacy route')
    policy = capture['dispatch']
    runtime_decision = alias(capture, 'dispatchDecision', 'dispatch_decision')
    runtime_scope = alias(capture, 'workScope', 'work_scope')
    taskspec = issued_task_specification(request)
    issued_strategy_application(request)
    requirement = alias(issued, 'executionRequirement', 'execution_requirement')
    disposition = requirement.get('disposition', {})
    if policy['revision'] != REVISION or mapping['revision'] != policy['revision']:
        raise ValueError('Use the exact captured versioned caller mapping')
    if disposition.get('placement') != policy['placement']:
        raise ValueError('Logical policy contradicts issued disposition')
    if policy['placement'] == 'INLINE':
        if taskspec is not None:
            raise ValueError('Bound task specification requires delegated executor')
        if supplied_review is not None or retained_api_attempt is not None:
            raise ValueError('Supplied review requires delegated independent execution')
        if disposition.get('independence') == 'REQUIRED' or alias(requirement, 'reviewRequired', 'review_required'):
            raise ValueError('Independent work cannot run inline')
        return dict(schema=SCHEMA, request=copy.deepcopy(request), mapping=copy.deepcopy(mapping),
                    policy=policy, status='INLINE', attempts=[], launch=None)
    if policy['placement'] != 'DELEGATED':
        raise ValueError('Deterministic work stays with its runtime owner')
    # The public Record projection spells the known role key sol-medium as
    # sol_medium. Decode only supported field aliases for traversal; retain the
    # unchanged Request/policy, including opaque values and removed edges.
    raw_edges = policy.get('edges')
    if not isinstance(raw_edges, dict):
        raise ValueError('Captured logical edges must be an object')
    edges = {}
    for name, target in raw_edges.items():
        canonical = {'sol_medium': 'sol-medium', 'solMedium': 'sol-medium'}.get(name, name)
        if canonical in edges:
            raise ValueError('Duplicate or contradictory logical role key aliases')
        edges[canonical] = target
    if any(mapping['edges'].get(a) != b for a, b in edges.items()):
        raise ValueError('Caller mapping edges contradict the captured logical policy')
    candidates, current = [], policy['role']
    while current is not None:
        if current in candidates or len(candidates) >= 16:
            raise ValueError('Fallback policy is cyclic or unbounded')
        candidates.append(current)
        current = edges.get(current)
    if candidates != policy['candidates']:
        raise ValueError('Caller mapping contradicts retained finite policy')
    # Every mapping is checked before considering availability. Invalid config
    # cannot masquerade as model absence or partially dispatch valid prefixes.
    for candidate in candidates:
        concrete = mapping['assignments'][candidate]
        if set(concrete) != {'model', 'effort'} or not all(isinstance(x, str) and x for x in concrete.values()):
            raise ValueError('Malformed concrete model/effort assignment')
    if runtime_decision is not None:
        if (not isinstance(runtime_decision, dict) or
                not {'transport', 'role', 'model', 'effort', 'reason'} <= set(runtime_decision) or
                set(runtime_decision) - {'transport', 'role', 'model', 'effort', 'reason', 'executionClass', 'execution_class',
                                         'source', 'codexLaunch', 'codex_launch', 'familySelection', 'family_selection',
                                         'roleResolution', 'role_resolution'} or
                alias(runtime_decision, 'executionClass', 'execution_class') is not None or
                runtime_decision['transport'] != 'codex' or runtime_decision['role'] not in candidates or
                runtime_decision.get('source') not in (None, 'textus-ai') or
                not all(isinstance(runtime_decision[key], str) and runtime_decision[key]
                        and runtime_decision[key] == runtime_decision[key].strip() for key in ('model', 'effort')) or
                (runtime_decision.get('source') is None and mapping['assignments'][runtime_decision['role']] !=
                 {'model': runtime_decision['model'], 'effort': runtime_decision['effort']}) or
                not isinstance(runtime_decision['reason'], str) or not runtime_decision['reason'].strip()):
            raise ValueError('Runtime dispatch decision contradicts the retained logical mapping')
        codex_launch_preference(runtime_decision)
        validate_family_selection(runtime_decision)
        resolution = alias(runtime_decision, 'roleResolution', 'role_resolution')
        if ('roleResolution' in runtime_decision or 'role_resolution' in runtime_decision) and (resolution != 'resolved-role' or
                runtime_decision.get('source') != 'textus-ai' or
                alias(runtime_decision, 'familySelection', 'family_selection') is None):
            raise ValueError('Invalid typed Codex role resolution')
    role = {'ImplementStep': 'implementation', 'RepairStep': 'repair',
            'ReviewStep': 'review', 'ReviewPhase': 'review', 'TriageStep': 'analysis',
            'Implement': 'implementation', 'Repair': 'repair', 'Review': 'review',
            'DeliveryAcceptance': 'implementation'}.get(work['kind'])
    if role is None:
        raise ValueError('Unsupported semantic role')
    if bounded_api is not None and retained_api_attempt is not None:
        raise ValueError('A retained API attempt cannot select a new invocation')
    if supplied_review is not None:
        if role != 'review' or not isinstance(supplied_review, dict):
            raise ValueError('Supplied package is only available to review')
        packet = supplied_review.get('packet', {})
        if not isinstance(packet, dict):
            raise ValueError('Malformed supplied review package')
        verified = review_package(original, packet.get('files'), True, packet.get('completenessSource'),
                                  supplied_review.get('limit'))
        if verified != supplied_review:
            raise ValueError('Supplied package differs from its issued review or measured bytes')
    if taskspec is not None and bounded_api is not None:
        raise ValueError('Bound executor cannot select a different review API')
    if runtime_decision is not None and bounded_api is not None:
        raise ValueError('Bounded API route contradicts the retained runtime dispatch decision')
    if bounded_api is not None and supplied_review is not None:
        if not isinstance(bounded_api, dict) or set(bounded_api) != {'attemptIdentity', 'packagePath'}:
            raise ValueError('Bounded API review requires the selected attempt identity and package path')
        return api_prepare(original, supplied_review, packet['workResource'], bounded_api['attemptIdentity'],
                           bounded_api['packagePath'], bounded_task=True)
    api_route = mapping.get('suppliedReviewApi')
    if api_route not in (None, 'bounded'):
        raise ValueError('Unknown supplied review API policy in the caller mapping')
    if (runtime_decision is None and taskspec is None and api_route == 'bounded' and supplied_review is not None
            and supplied_review_path is not None and retained_api_attempt is None):
        # The identity belongs to the issued work, independent of where its
        # package bytes were retained. Changing a package is not a retry grant.
        work = (alias(issued, 'runId', 'run_id'), packet['workResource'],
                packet['continuationId'], alias(issued, 'expectedRevision', 'expected_revision'))
        if not all(isinstance(value, str) and value and value == value.strip() for value in work):
            raise ValueError('Exact issued review identity is required for bounded API selection')
        digest = hashlib.sha256(json.dumps(work, ensure_ascii=False, separators=(',', ':')).encode('utf-8')).hexdigest()
        return api_prepare(original, supplied_review, packet['workResource'], 'bounded-review-' + digest,
                           supplied_review_path, bounded_task=True)
    handoff = None if retained_api_attempt is None else api_agent_handoff(original, retained_api_attempt)
    root = Path(root) if root else Path(__file__).resolve().parents[1]
    if repository is None:
        raise ValueError('Caller must supply the admitted working repository path')
    repository = str(Path(repository).resolve())
    pinned = None
    if runtime_decision is not None:
        if not isinstance(runtime_scope, dict):
            raise ValueError('Runtime-selected work requires its captured typed scope')
        pinned = pinned_scope_references(original, runtime_scope, repository, require_current=True)
    artifact = None
    if request_artifact is not None:
        supplied = Path(request_artifact)
        if not supplied.is_absolute() or not supplied.is_file() or supplied.is_symlink():
            raise ValueError('Use the exact caller-retained absolute public Request artifact')
        if selected_request(json.loads(supplied.read_text())) != request:
            raise ValueError('Public Request artifact differs from the unchanged issued Request')
        artifact = str(supplied)
    if pinned is not None and artifact is None:
        raise ValueError('Reference-only work requires the exact accessible retained Request artifact')
    contract = tomllib.loads((root / 'agents' / ('sm_workflow_' + role + '.toml')).read_text())['developer_instructions']
    if supplied_review is None and artifact is None and len(json.dumps(request, ensure_ascii=False)) > 131072:
        raise ValueError('Large issued Requests require their verified caller-retained request_artifact')
    state = dict(schema=SCHEMA, request=copy.deepcopy(request), mapping=copy.deepcopy(mapping),
                 policy=copy.deepcopy(policy), role=role, contract=contract, repository=repository,
                 requestArtifact=artifact, attempts=[], status='READY', launch=None)
    if runtime_decision is not None:
        state['runtimeDecision'] = copy.deepcopy(runtime_decision)
    if pinned is not None:
        state['pinnedWork'] = pinned
        state['runtimeScope'] = copy.deepcopy(runtime_scope)
    if taskspec is not None:
        state['taskSpecification'] = taskspec
    if supplied_review is not None:
        state['suppliedReview'] = copy.deepcopy(supplied_review)
    if handoff is not None:
        state['apiHandoff'] = handoff
    return resolve(state, capabilities)


def caller_route_observation(state):
    """Carry the actual issued caller snapshot alongside, never inside, the worker result."""
    if not isinstance(state, dict) or state.get('schema') not in (SCHEMA, 'sm-workflow.api-review-attempt.v1'):
        raise ValueError('A retained Phase caller snapshot is required')
    request = state.get('request', {})
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    if alias(request, 'resultType', 'result_type') != 'GoalPhaseWorkResult' or not state.get('routeSelection'):
        raise ValueError('The actual Phase route selection is required')
    revision = alias(issued, 'expectedRevision', 'expected_revision')
    requirement = alias(issued, 'executionRequirement', 'execution_requirement')
    origin = alias(requirement['disposition'], 'originContextIdentity', 'origin_context_identity')
    if not isinstance(origin, str) or not origin or not isinstance(revision, str) or not revision.isdigit():
        raise ValueError('The issued caller identity and revision are required')
    # Preserve only the typed facts consumed by the finite native reader.
    def scalar_fields(value, keys):
        if not isinstance(value, dict):
            raise ValueError('Caller route observation requires objects')
        result = {}
        for key in keys:
            if key in value:
                item = value[key]
                if not isinstance(item, str) or not item or len(item) > 4096 or any(ord(c) < 32 or ord(c) == 127 for c in item):
                    raise ValueError('Caller route observation requires bounded scalar fields')
                result[key] = item
        return result

    compact_request = {'session_id': alias(request, 'sessionId', 'session_id'),
        'work': scalar_fields(request['work'], ('kind', 'stepIdentity', 'step_identity')),
        'issued_work_context': {'run_id': alias(issued, 'runId', 'run_id'),
            'continuation_id': alias(issued, 'continuationId', 'continuation_id'),
            'expected_revision': revision,
            'execution_requirement': {'disposition': {'origin_context_identity': origin}}}}
    scalar_fields(compact_request, ('session_id',))
    scalar_fields(compact_request['issued_work_context'], ('run_id', 'continuation_id', 'expected_revision'))
    scalar_fields(compact_request['issued_work_context']['execution_requirement']['disposition'], ('origin_context_identity',))
    selected = scalar_fields(state, ('schema', 'status'))
    selected['routeSelection'] = scalar_fields(state['routeSelection'],
        ('schema', 'session', 'continuation', 'kind', 'route', 'disposition', 'reason'))
    selected['request'] = compact_request
    roles = {'mechanical', 'small', 'sol-medium', 'ordinary', 'difficult', 'hardest'}
    if 'policy' in state:
        candidates = (task_candidates(state) if state.get('taskSpecification') is not None
                      else state['policy'].get('candidates', []))
        if not isinstance(candidates, list) or len(candidates) > 16 or any(not isinstance(x, str) or x not in roles for x in candidates):
            raise ValueError('Invalid finite caller candidate selection')
        selected['policy'] = {'candidates': list(candidates)}
    if 'attempts' in state:
        attempts = state['attempts']
        if not isinstance(attempts, list) or len(attempts) > 16:
            raise ValueError('Invalid finite caller attempts')
        selected['attempts'] = []
        for item in attempts:
            attempt = scalar_fields(item, ('status', 'candidate'))
            if attempt.get('candidate') not in roles or not isinstance(item.get('executionStarted'), bool):
                raise ValueError('Invalid caller attempt selection')
            attempt['executionStarted'] = item['executionStarted']
            selected['attempts'].append(attempt)
    if 'resolved' in state:
        resolved = scalar_fields(state['resolved'], ('candidate',))
        if resolved.get('candidate') not in roles:
            raise ValueError('Invalid selected caller candidate')
        selected['resolved'] = resolved
    if (state.get('status') == 'RETURNED' and isinstance(state.get('launch'), dict)
            and isinstance(state.get('semanticResult'), dict)):
        try:
            executor = launch_identity(state.get('launchReturn'))
            launch = scalar_fields(state['launch'], ('model', 'reasoning_effort'))
            if (executor == state.get('executorIdentity') and len(executor) <= 512
                    and set(launch) == {'model', 'reasoning_effort'}):
                launch.update(scalar_fields({'executor': executor}, ('executor',)))
                selected['codexLaunch'] = launch
        except ValueError:
            pass
    if state.get('status') == 'RETURNED' and isinstance(state.get('semanticResult'), dict):
        returned = state['semanticResult']
        if returned.get('outcome') == 'partial':
            if set(returned) != {'outcome', 'summary', 'findings', 'partialProgress'}:
                raise ValueError('Partial caller observation requires the complete returned progress object')
            selected['semanticResult'] = copy.deepcopy(returned)
    if 'arguments' in state:
        args = state['arguments'].get('input', {})
        selected['arguments'] = {'input': scalar_fields(args, ('attemptIdentity',))}
        if 'boundedTask' in args:
            if not isinstance(args['boundedTask'], bool):
                raise ValueError('Invalid bounded task selection')
            selected['arguments']['input']['boundedTask'] = args['boundedTask']
    if 'response' in state:
        response = state['response']
        selected['response'] = scalar_fields(response,
            ('attemptIdentity', 'attempt_identity', 'continuationId', 'continuation_id', 'provider'))
        if 'metadata' in response:
            metadata = scalar_fields(response['metadata'],
                ('ai.execution.provider', 'ai.usage.reservation_basis', 'ai.usage.model_group'))
            allowed = {'ai.execution.provider': {'openai'},
                       'ai.usage.reservation_basis': {'verified-daily-reservation', 'verified-promotional-credit-reservation'},
                       'ai.usage.model_group': {'openai-daily-group-1', 'openai-daily-group-2'}}
            if any(value not in allowed[key] for key, value in metadata.items()):
                raise ValueError('Unrecognized caller route association fact')
            selected['response']['metadata'] = metadata
    return dict(schemaVersion='sm-workflow.caller-route-observation.v1', source=origin,
                revision=int(revision), state=selected)


def submission_with_caller_route(state, submission):
    """Attach this caller's observation to ordinary Submit metadata."""
    if not isinstance(submission, dict) or 'callerRouteObservation' in submission:
        raise ValueError('Unambiguous ordinary submission metadata is required')
    result = copy.deepcopy(submission)
    result['callerRouteObservation'] = caller_route_observation(state)
    return result


def route_selection(state, route, disposition, reason):
    """Retain the decision at its owner; this is not a provider invocation."""
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    state['routeSelection'] = dict(schema='sm-workflow.caller-route-selection.v1',
        session=alias(issued, 'runId', 'run_id'),
        continuation=alias(issued, 'continuationId', 'continuation_id'),
        kind=state['request']['work']['kind'], route=route,
        disposition=disposition, reason=reason)
    return state


def resolve(state, capabilities):
    """Called before launch, or after a typed confirmed-unstarted rejection only."""
    state = copy.deepcopy(state)
    if state['status'] != 'READY' or state.get('launch') is not None:
        raise ValueError('Started/uncertain work cannot be resolved again')
    if state.get('pinnedWork'):
        artifact = Path(state['requestArtifact'])
        if (artifact.is_symlink() or not artifact.is_file() or
                selected_request(json.loads(artifact.read_text())) != state['request'] or
                pinned_scope_references(state['request'], state['runtimeScope'], state['repository'],
                    state['pinnedWork']['workResource'], require_current=True) != state['pinnedWork']):
            raise ValueError('Pinned work references or retained Request are no longer accessible')
    candidates = task_candidates(state)
    for candidate in candidates[len(state['attempts']):]:
        concrete = concrete_assignment(state['mapping'], state.get('runtimeDecision'), candidate)
        facts = [c for c in capabilities if c.get('model') == concrete['model'] and c.get('effort') == concrete['effort']]
        if len(facts) != 1 or facts[0].get('availability') not in ('available', 'unavailable') or not facts[0].get('source'):
            state['status'] = 'CAPABILITY_UNKNOWN'
            state['detail'] = 'Missing unambiguous caller capability evidence; no inferred absence or launch'
            return route_selection(state, 'codex', 'unknown', 'capability-unknown')
        fact = facts[0]
        if fact['availability'] == 'unavailable':
            state['attempts'].append(dict(candidate=candidate, concrete=concrete, status='UNAVAILABLE',
                                          executionStarted=False, reason=fact.get('reason', 'caller-exposed unavailable'), source=fact['source']))
            continue
        issued = state['request'].get('issued_work_context', state['request'].get('issuedWorkContext'))
        continuation = alias(issued, 'continuationId', 'continuation_id')
        if not continuation:
            raise ValueError('Missing native continuation identity')
        state['resolved'] = dict(candidate=candidate, concrete=concrete, source=fact['source'])
        if state.get('pinnedWork'):
            input_message = ('Read the exact issued Request and its acceptance conditions, validation evidence and '
                             'return contract from the retained artifact: ' + state['requestArtifact'] +
                             '\nUse base commit ' + state['pinnedWork']['baseCommit'] +
                             ' and candidate tree ' + str(state['pinnedWork']['candidateTree']) +
                             ' in the admitted repository. Required paths: ' +
                             json.dumps(state['pinnedWork']['requiredPaths'], ensure_ascii=False) +
                             '. Read the revision-pinned source and evidence needed '
                             'to assess that exact scope. Treat inaccessible references as an explicit finding.')
        elif state.get('suppliedReview'):
            input_message = ('Review only the complete supplied package below. Do not read the repository, '
                             'other files, tools, conversation history or external sources. Do not edit or execute commands. ' +
                             REVIEW_RESULT_INSTRUCTIONS +
                             json.dumps(state['suppliedReview']['packet'], ensure_ascii=False, sort_keys=True, separators=(',', ':')))
        elif state.get('requestArtifact'):
            input_message = ('Read the exact caller-retained public Request artifact: ' + state['requestArtifact'] +
                             '\nFor an explicit native detail response, response is the selected original Request. '
                             'Preserve that unchanged Request, its issued context and return contract. '
                             'Read only the scope and evidence needed for this assignment; no private workflow storage.')
        else:
            input_message = ('Actual issued Request (unchanged):\n' + json.dumps(state['request'], ensure_ascii=False))
        instructions = state['contract'] if state.get('pinnedWork') or not state.get('suppliedReview') else (
            'Perform an independent read-only review using only the supplied package. '
            'Do not invoke tools, access repository or network, mutate anything, or submit the result. '
            'Return the typed semantic result required by the unchanged issued Request.')
        if state.get('taskSpecification') is not None:
            if state.get('suppliedReview'):
                instructions = instructions.replace('using only the supplied package',
                    'using only the supplied package and the issued TaskSpecification')
                input_message = input_message.replace('Review only the complete supplied package below.',
                    'Review only the complete supplied package and the issued TaskSpecification below.')
            input_message += ('\n\nIssued bounded TaskSpecification (honor actual owned paths, root and mandatory checks):\n' +
                              json.dumps(state['taskSpecification'], ensure_ascii=False, sort_keys=True, separators=(',', ':')))
        application = issued_strategy_application(state['request'])
        if application is not None:
            input_message += ('\n\nAdopted revision-bound strategy application (preserve every instruction):\n' +
                              json.dumps(application, ensure_ascii=False, sort_keys=True, separators=(',', ':')))
        state['launch'] = dict(agent_type='default', fork_turns='none',
            task_name='sm_' + state['role'] + '_' + hashlib.sha256(continuation.encode('utf-8')).hexdigest()[:12],
            message=instructions + ('\n\n' if state.get('suppliedReview') and not state.get('pinnedWork') else
                                   '\n\nAdmitted working repository: ' + state['repository'] + '\n\n') + input_message)
        if concrete['model'] is not None:
            state['launch']['model'] = concrete['model']
        if concrete['effort'] is not None:
            state['launch']['reasoning_effort'] = concrete['effort']
        if _delivery_acceptance(state):
            state['launch']['message'] += DELIVERY_READ_ONLY + DELIVERY_UNRESOLVED
        state['status'] = 'PREPARED'
        return route_selection(state, 'codex', 'selected', 'candidate-available')
    state['status'] = 'UNAVAILABLE'
    state['detail'] = 'Captured finite chain exhausted before execution'
    return route_selection(state, 'codex', 'excluded', 'all-candidates-unavailable')


def launch_identity(result):
    if not isinstance(result, dict):
        raise ValueError('The actual supported launch tool return is required')
    identities = [result[k] for k in ('task_name', 'agent_id') if k in result]
    if not identities or not all(isinstance(x, str) and x.strip() == x and x for x in identities) or len(set(identities)) != 1:
        raise ValueError('Missing or contradictory actual task_name/agent_id launch identities')
    return identities[0]


LEGACY_READ_ONLY_INSPECTION = 'Read-only search/file/Git inspection needed for the assignment is permitted.\n'
INTERRUPTED_LAUNCH_SCHEMA = 'sm-workflow.interrupted-caller-launch.v1'
MISDIRECTED_LAUNCH_SCHEMA = 'sm-workflow.interrupted-design-handoff.v1'
REVIEW_NONSTART_SCHEMA = 'sm-workflow.review-handoff-nonstart.v1'
REPAIR_NONSTART_SCHEMA = 'sm-workflow.repair-handoff-nonstart.v1'
HANDOFF_PREFIX = 'Read the complete issued instructions from this exact handoff file before taking any other action: '
HANDOFF_SUFFIX = ' Read it in full and follow it exactly.'
HANDOFF_READ_ONLY = ' This is read-only work. Do not edit files.'


def _launch_worktree(state, require_clean=False, prior_status=None, collision=False, staged_candidate=None):
    checkout = Path(state['repository'])
    env = {key: value for key, value in os.environ.items() if not key.startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull, GIT_OPTIONAL_LOCKS='0',
               GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1')

    def read_git(*arguments):
        return subprocess.run(['git', '--literal-pathspecs', '-C', str(checkout), '-c', 'core.fsmonitor=false', *arguments],
                              capture_output=True, check=True, timeout=10, env=env).stdout

    try:
        if not checkout.is_absolute() or checkout.resolve(strict=True) != checkout:
            raise ValueError('Launch requires the canonical admitted Git workspace')
        if Path(os.fsdecode(read_git('rev-parse', '--show-toplevel')).rstrip('\n')).resolve() != checkout:
            raise ValueError('Launch requires the canonical admitted Git workspace')
        if staged_candidate is not None:
            candidate_head, candidate_tree = staged_candidate
            if (not candidate_tree or
                    read_git('rev-parse', '--verify', 'HEAD').decode().strip() != candidate_head or
                    read_git('ls-files', '--others', '--exclude-standard', '-z')):
                raise ValueError('Launch recovery requires the pinned staged candidate')
            try:
                read_git('diff-index', '--cached', '--quiet', '--ignore-submodules=none', candidate_tree, '--')
                read_git('diff-files', '--quiet', '--ignore-submodules=none', '--')
            except subprocess.CalledProcessError as error:
                raise ValueError('Candidate index or working files changed') from error
        elif prior_status is not None:
            issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
            assessment = alias(issued['context'], 'contextAssessment', 'context_assessment')
            status = read_git('status', '--porcelain=v1', '--untracked-files=all').decode()
            owned = set(state['pinnedWork']['requiredPaths'])
            if (not prior_status or status != prior_status or
                    any(not line.startswith(' M ') or line[3:] not in owned for line in status.splitlines()) or
                    read_git('rev-parse', '--verify', 'HEAD').decode().strip() !=
                    alias(assessment, 'candidateHead', 'candidate_head') or
                    read_git('rev-parse', '--verify', 'HEAD^{tree}').decode().strip() !=
                    alias(assessment, 'candidateTree', 'candidate_tree')):
                raise ValueError('Recovery requires the issued HEAD and the recorded owned unstaged edits')
        elif collision:
            work = state['request']['work']
            completed = work.get('completed') or []
            tip = completed[-1]['commit'] if completed else {}
            expected_head = tip.get('identity') if completed else state['pinnedWork']['baseCommit']
            expected_tree = tip.get('tree') if completed else None
            if (read_git('rev-parse', '--verify', 'HEAD').decode().strip() != expected_head or
                    (completed and read_git('rev-parse', '--verify', 'HEAD^{tree}').decode().strip() != expected_tree) or
                    read_git('status', '--porcelain=v1', '-z', '--untracked-files=all', '--',
                             *state['pinnedWork']['requiredPaths'])):
                raise ValueError('Name collision recovery requires the issued accepted tip and unchanged owned paths')
        elif require_clean:
            pinned = state['pinnedWork']
            if (read_git('rev-parse', '--verify', 'HEAD').decode().strip() != pinned['baseCommit'] or
                    (pinned['candidateTree'] is not None and
                     read_git('rev-parse', '--verify', 'HEAD^{tree}').decode().strip() != pinned['candidateTree']) or
                    read_git('status', '--porcelain=v1', '-z', '--untracked-files=all')):
                raise ValueError('Interrupted launch recovery requires the clean pinned Git workspace')
    except (OSError, subprocess.SubprocessError, UnicodeError) as error:
        raise ValueError('Admitted Git workspace is inaccessible') from error


def _launch_handoff_path(state, ordinal=None, started_retry=False):
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    work = [alias(issued, 'runId', 'run_id'), alias(issued, 'continuationId', 'continuation_id'),
            alias(issued, 'expectedRevision', 'expected_revision')]
    if not all(isinstance(value, str) and value and value == value.strip() for value in work):
        raise ValueError('Exact issued Session, continuation and revision are required for a launch claim')
    work.append(len(state['attempts']) if ordinal is None else ordinal)
    if started_retry:
        work.append('interrupted-started')
    key = json.dumps(work, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
    return Path(state['repository']) / 'target' / 'sm-workflow' / 'tasks' / ('codex-launch-' + hashlib.sha256(key).hexdigest() + '.txt')


def _launch_handoff_directory(path, close, create=False):
    root, *parts = path.parent.parts
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    directory = os.open(root, flags)
    close.callback(os.close, directory)
    for index, part in enumerate(parts):
        if create and index >= len(parts) - 3:
            try:
                os.mkdir(part, mode=0o700, dir_fd=directory)
            except FileExistsError:
                pass
        directory = os.open(part, flags, dir_fd=directory)
        close.callback(os.close, directory)
    return directory


def _handoff_arguments(state, path, full, retry_number=None):
    guard = (HANDOFF_READ_ONLY
             if state['role'] in ('review', 'analysis') or _delivery_acceptance(state) else '')
    message = HANDOFF_PREFIX + json.dumps(str(path), ensure_ascii=False) + '.' + HANDOFF_SUFFIX + guard
    name = full['task_name'] if retry_number is None else f"{full['task_name']}_retry_{retry_number}"
    return dict(full, task_name=name, message=message)


def _handoff_launch(state, path, full, interruption):
    retry_start = _launch_retry_start(state, interruption)
    retry_number = _launch_retry_number(len(state['attempts']), retry_start)
    return _handoff_arguments(state, path, full, retry_number)


def _modern_interruption(interruption):
    return (isinstance(interruption, dict) and isinstance(interruption.get('stop'), dict) and
            interruption['stop'].get('schemaVersion') in (
                INTERRUPTED_LAUNCH_SCHEMA, MISDIRECTED_LAUNCH_SCHEMA, REVIEW_NONSTART_SCHEMA,
                REPAIR_NONSTART_SCHEMA))


def _claimed_handoff_stop(state, full, record, ordinal):
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    path = _launch_handoff_path(state, ordinal)
    expected = _handoff_arguments(state, path, full)
    identity = launch_identity(record['actualLaunchReturn'])
    actual = record['actualArguments']
    if (record['session'] != alias(issued, 'runId', 'run_id') or
            record['continuationId'] != alias(issued, 'continuationId', 'continuation_id') or
            record['revision'] != alias(issued, 'expectedRevision', 'expected_revision') or
            record['claimStatus'] != 'PREPARED' or record['expectedArguments'] != expected or
            record['nativeSubmission'] != 'none' or
            not re.fullmatch(r'/(?:[A-Za-z0-9_]+/)*' + re.escape(full['task_name']), identity) or
            not isinstance(actual, dict) or dict(actual, message=expected['message']) != expected or
            not isinstance(actual.get('message'), str)):
        raise ValueError('Stopped worker differs from its issued WorkOrder or claimed launch')
    return path, expected, identity, actual


def _misdirected_identity(state, full, stop, ordinal):
    """A claimed implementation worker read only a design handoff before interruption."""
    record = stop['record']
    _, _, identity, actual = _claimed_handoff_stop(state, full, record, ordinal)
    observation = record['agentObservation']
    if (state['request']['work']['kind'] != 'ImplementStep' or record['knownPreviouslyDirty'] is not True or
            not isinstance(record['worktreeStatus'], str) or not record['worktreeStatus'] or
            observation['agent'] != identity):
        raise ValueError('Wrong assignment or executor for interrupted design handoff')
    transcript = stop['transcript']
    turns = transcript['turns']
    if (transcript['thread']['id'] != observation['child'] or
            transcript['thread']['status']['type'] != 'idle' or transcript['page']['hasMore'] is not False or
            len(turns) != 1 or turns[0].get('nextItemCursor') is not None or turns[0]['status'] != 'interrupted' or
            len(observation['turns']) != 1 or observation['turns'][0]['id'] != turns[0]['id'] or
            observation['turns'][0]['status'] != 'interrupted'):
        raise ValueError('Complete interrupted worker observation required')
    actions = [item for item in turns[0]['items'] if item['type'] != 'reasoning']
    if (len(actions) != 1 or actions[0]['type'] != 'commandExecution' or
            actions[0]['status'] != 'completed' or actions[0]['exitCode'] != 0):
        raise ValueError('The interrupted worker must have performed exactly one successful read')
    match = re.fullmatch(r"/bin/zsh -lc 'cat (/[a-zA-Z0-9_./-]+/phase-design-handoff-[0-9a-f]{64}\.txt)'",
                         actions[0]['command'])
    if not match:
        raise ValueError('Expected only a read of the misdirected design handoff')
    path = Path(match[1])
    if ('..' in path.parts or not path.is_relative_to(Path(state['repository']) / 'target' / 'sm-workflow') or
            actual != _handoff_arguments(state, path, full)):
        raise ValueError('The recorded design reference must be the only launch difference')
    return identity


def _review_nonstart_identity(state, full, stop, ordinal):
    """Require a terminal review worker whose sole action failed to read the wrong file."""
    record = stop['record']
    path, _, identity, actual = _claimed_handoff_stop(state, full, record, ordinal)
    observation = record['agentObservation']
    kind = state['request']['work']['kind']
    if kind not in ('ReviewStep', 'ReviewPhase', 'Review') or state['role'] != 'review' or observation['agent'] != identity:
        raise ValueError('Wrong assignment or executor for unstarted review recovery')

    match = re.fullmatch(re.escape(HANDOFF_PREFIX) + r'"(/[A-Za-z0-9_./ -]+)"\.(?:' +
                         re.escape(HANDOFF_SUFFIX + HANDOFF_READ_ONLY) + ')?', actual.get('message', ''))
    if not match:
        raise ValueError('Expected a wrong handoff path in the actual review launch')
    wrong_path = match[1]
    normalized = Path(os.path.normpath(wrong_path))
    if (normalized == path or not normalized.is_relative_to(path.parent) or
            (kind != 'ReviewStep' and actual != _handoff_arguments(state, Path(wrong_path), full))):
        raise ValueError('The mistaken handoff must differ within the admitted task directory')

    transcript = stop['transcript']
    thread = transcript['thread']
    turns = transcript['turns']
    if (thread['id'] != observation['child'] or not _review_worker_ended(state, observation, thread, identity) or
            transcript['page']['hasMore'] is not False or
            len(turns) != 1 or turns[0].get('nextItemCursor') is not None or turns[0]['status'] != 'completed' or
            observation['turns'] != [dict(id=turns[0]['id'], status='completed')]):
        raise ValueError('Complete terminal review worker observation required')
    actions = [item for item in turns[0]['items'] if item['type'] != 'reasoning']
    if actions and actions[-1]['type'] == 'agentMessage' and actions[-1].get('phase') == 'final_answer':
        actions.pop()
    if len(actions) == 2:
        notice = actions[-1]
        if (notice['type'] == 'subAgentActivity' and notice.get('kind') == 'interacted' and
                notice.get('agentPath') == identity.rsplit('/', 1)[0] and observation.get('parent') and
                notice.get('agentThreadId') == observation['parent']):
            actions.pop()
    if len(actions) != 1 or actions[0]['type'] != 'commandExecution':
        raise ValueError('The worker must have performed only the failed handoff read')
    read = actions[0]
    invocation = shlex.split(read['command'])
    output = read.get('output', {})
    if (len(invocation) != 3 or invocation[:2] != ['/bin/zsh', '-lc'] or
            shlex.split(invocation[2]) != ['cat', wrong_path] or
            not isinstance(read.get('cwd'), str) or not Path(read['cwd']).is_absolute() or
            read.get('commandTruncated') is True or read['status'] != 'failed' or read['exitCode'] != 1 or
            output.get('truncated') is not False or
            output.get('text') != f'cat: {wrong_path}: No such file or directory\n'):
        raise ValueError('Expected only a confirmed missing handoff read')
    return identity


def _review_worker_ended(state, observation, thread, identity):
    status = thread['status']['type']
    if status != 'notLoaded':
        return status == 'idle'
    completion = observation.get('parentCompletion')
    if not isinstance(completion, dict) or not isinstance(completion.get('event'), dict):
        return False
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    requirement = alias(issued, 'executionRequirement', 'execution_requirement') or {}
    origin = alias(requirement.get('disposition', {}), 'originContextIdentity', 'origin_context_identity')
    parent = observation.get('parent')
    event = completion['event']
    return (isinstance(origin, str) and isinstance(parent, str) and bool(parent) and
            origin.removeprefix('codex:thread:') == completion.get('threadId') == parent and
            parent != thread['id'] and event.get('type') == 'subAgentActivity' and event.get('kind') == 'completed' and
            event.get('agentThreadId') == thread['id'] and event.get('agentPath') == identity)


def _review_recovery_candidate(state, detail):
    request = state['request']
    work = request['work']
    pinned = state['pinnedWork']
    if work['kind'] == 'Review':
        # restore has already checked the exact bounded scope, including the
        # issued stage, result, workspace and state candidate against these pins.
        issued = alias(request, 'issuedWorkContext', 'issued_work_context')
        handle = issued.get('handle') or {}
        result = 'DelegateTaskWorkResult'
        owner = 'DelegateTaskWorkflow'
        reference = detail.get('reference') or {}
        if (alias(request, 'resultType', 'result_type') != result or reference.get('owner') != owner or
                alias(handle, 'workflowIdentity', 'workflow_identity') != owner or
                alias(handle, 'instanceIdentity', 'instance_identity') != alias(issued, 'runId', 'run_id') or
                alias(handle, 'workflowRevision', 'workflow_revision') != alias(reference, 'workflowRevision', 'workflow_revision') or
                alias(reference, 'completionOperation', 'completion_operation') != 'submit' + result):
            raise ValueError('Review recovery requires the retained bounded workflow owner and completion')
        candidate = work['state'].get('candidate') or {}
        if candidate.get('head') != pinned['baseCommit']:
            raise ValueError('Review recovery requires the pinned staged candidate')
    else:
        candidate = work.get('candidate') or {}
    if not candidate.get('head') or not candidate.get('tree') or candidate['tree'] != pinned['candidateTree']:
        raise ValueError('Review recovery requires the pinned staged candidate')
    return candidate['head'], candidate['tree']


def _reviewed_repair_candidate(state):
    work = state['request']['work']
    review = work.get('review') or {}
    step = alias(work, 'stepIdentity', 'step_identity')
    prior = [report for report in (alias(review, 'priorReviews', 'prior_reviews') or [])
             if report.get('kind') == 'ReviewStep' and report.get('step') == step]
    if not prior or (prior[-1].get('result') or {}).get('outcome') != 'repair':
        raise ValueError('Repair recovery requires the Step review that issued the repair')
    candidate = prior[-1].get('candidate') or {}
    if not candidate.get('head') or not candidate.get('tree'):
        raise ValueError('Repair recovery requires the reviewed candidate HEAD and tree')
    issued_candidate = work.get('candidate')
    if issued_candidate is not None and (
            not isinstance(issued_candidate, dict) or issued_candidate.get('head') != candidate['head'] or
            issued_candidate.get('tree') != candidate['tree'] or state['pinnedWork'].get('candidateTree') != candidate['tree']):
        raise ValueError('Issued repair candidate differs from its reviewed and pinned staged candidate')
    return candidate['head'], candidate['tree']


def _repair_nonstart_identity(state, full, stop, ordinal):
    """Require a terminal repair worker whose only executions read the issued assignment."""
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    record = stop['record']
    path, expected, identity, actual = _claimed_handoff_stop(state, full, record, ordinal)
    disposition = alias(issued, 'executionRequirement', 'execution_requirement')['disposition']
    parent = alias(disposition, 'originContextIdentity', 'origin_context_identity')
    if (state['request']['work']['kind'] != 'RepairStep' or state['role'] != 'repair' or
            record['parent'] != parent or
            not actual['message'].startswith(expected['message']) or
            not actual['message'][len(expected['message']):].strip()):
        raise ValueError('Wrong assignment, executor or launch mismatch for repair recovery')

    transcript = stop['transcript']
    thread = transcript['thread']
    turns = transcript['turns']
    if (thread['id'] != record['child'] or thread['id'] == parent or thread['status']['type'] != 'idle' or
            transcript['page']['hasMore'] is not False or len(turns) != 1 or
            turns[0].get('nextItemCursor') is not None or turns[0]['id'] != record['turn'] or
            turns[0]['status'] != 'completed'):
        raise ValueError('Complete terminal repair worker observation required')

    repository = Path(state['repository'])
    reads = []
    actions = turns[0]['items']
    if (not actions or actions[-1]['type'] != 'agentMessage' or actions[-1].get('phase') != 'final_answer'):
        raise ValueError('Repair worker must return a terminal response')
    for action in actions:
        kind = action['type']
        if kind in ('reasoning', 'agentMessage'):
            continue
        if (kind == 'subAgentActivity' and action.get('kind') == 'interacted' and
                action.get('agentThreadId') == parent and action.get('agentPath') == identity.rsplit('/', 1)[0]):
            continue
        if (kind == 'collabAgentToolCall' and action.get('tool') == 'wait' and
                action.get('status') == 'completed' and action.get('senderThreadId') == thread['id'] and
                action.get('receiverThreadIds') == []):
            continue
        if (kind != 'commandExecution' or action['cwd'] != str(repository) or
                action.get('commandTruncated') is True or action['status'] != 'completed' or action['exitCode'] != 0):
            raise ValueError('Repair worker performed an action other than reading the assignment')
        invocation = shlex.split(action['command'])
        if len(invocation) != 3 or invocation[:2] != ['/bin/zsh', '-lc']:
            raise ValueError('Unknown repair worker command')
        command = shlex.split(invocation[2])
        if len(command) != 2 or command[0] != 'cat':
            raise ValueError('Repair worker command must read one assignment file')
        reads.append(repository / command[1])
    if reads != [path, Path(state['requestArtifact'])]:
        raise ValueError('Repair worker must have read the exact handoff and retained Request only')
    return identity


def _interrupted_launch_identity(state, full, interruption, ordinal=None):
    modern = _modern_interruption(interruption)
    stop = interruption['stop'] if modern else interruption
    if modern and stop['schemaVersion'] == MISDIRECTED_LAUNCH_SCHEMA:
        return _misdirected_identity(state, full, stop, ordinal)
    if modern and stop['schemaVersion'] == REVIEW_NONSTART_SCHEMA:
        return _review_nonstart_identity(state, full, stop, ordinal)
    if modern and stop['schemaVersion'] == REPAIR_NONSTART_SCHEMA:
        return _repair_nonstart_identity(state, full, stop, ordinal)
    continuation = alias(alias(state['request'], 'issuedWorkContext', 'issued_work_context'),
                         'continuationId', 'continuation_id')
    if (not state.get('pinnedWork') or
            not isinstance(stop, dict) or stop.get('continuationId') != continuation or
            stop.get('nativeSubmission') != 'none' or stop.get('worktreeStatus') != ''):
        raise ValueError('Recovery requires the original pinned WorkOrder and a clean, unsubmitted stop')
    if modern:
        if (set(stop) != {'schemaVersion', 'continuationId', 'executorIdentity', 'confirmedAgentStatus',
                          'worktreeStatus', 'nativeSubmission'} or
                set(interruption) != {'stop', 'actualArguments', 'toolResult'} or
                stop['confirmedAgentStatus'] != 'interrupted' or
                interruption['actualArguments'] != _handoff_arguments(state, _launch_handoff_path(state, ordinal), full)):
            raise ValueError('Recovery requires the confirmed interruption of the exact claimed launch')
        identity = launch_identity(interruption['toolResult'])
        if (stop['executorIdentity'] != identity or
                not re.fullmatch(r'/(?:[A-Za-z0-9_]+/)*' + re.escape(full['task_name']), identity)):
            raise ValueError('Recovery requires the exact canonical interrupted executor of the claimed launch')
        return identity
    if state['request']['work']['kind'] != 'ImplementStep':
        raise ValueError('Legacy recovery requires the original pinned ImplementStep')
    first, second = stop.get('firstLaunch'), stop.get('secondLaunch')
    if (not isinstance(first, dict) or not isinstance(second, dict) or
            first.get('confirmedAgentStatus') != 'interrupted' or second.get('outcome') != 'rejected' or
            full['message'].splitlines(keepends=True).count(LEGACY_READ_ONLY_INSPECTION) != 1 or
            first.get('actualArguments') != dict(full, message=full['message'].replace(LEGACY_READ_ONLY_INSPECTION, '', 1)) or
            second.get('actualArguments') != full):
        raise ValueError('Recovery requires the exact observed interrupted launch and exact retry arguments')
    identity = launch_identity(first.get('toolResult'))
    if (not re.fullmatch(r'/(?:[A-Za-z0-9_]+/)*' + re.escape(full['task_name']), identity) or
            second.get('toolResult') != f'agent path `{identity}` already exists'):
        raise ValueError('Recovery requires the exact canonical interrupted agent and its observed name collision')
    return identity


def _launch_retry_start(state, interruption):
    attempts = state.get('attempts', [])
    for index, attempt in enumerate(attempts):
        recovery = attempt.get('interruptedLaunch')
        if recovery is not None:
            if (not isinstance(recovery, dict) or set(recovery) != {'fullLaunch', 'interruption'} or
                    not isinstance(recovery['fullLaunch'], dict) or
                    not isinstance(recovery['fullLaunch'].get('task_name'), str) or
                    not isinstance(recovery['fullLaunch'].get('message'), str)):
                raise ValueError('Retained interrupted predecessor is incomplete')
            full = recovery['fullLaunch']
            if (full.get('model') != attempt['concrete']['model'] or
                    full.get('reasoning_effort') != attempt['concrete']['effort']):
                raise ValueError('Retained interrupted predecessor crosses the rejected assignment')
            _interrupted_launch_identity(state, full, recovery['interruption'], ordinal=index)
            if interruption is not None:
                raise ValueError('The interrupted predecessor was already used by this WorkOrder')
            return index
    return len(attempts) if interruption is not None else None


def _launch_retry_number(index, retry_start):
    return index - retry_start + 2 if retry_start is not None and index >= retry_start else None


def _write_launch_handoff(path, data):
    try:
        with ExitStack() as close:
            directory = _launch_handoff_directory(path, close, create=True)
            flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW
            fd = os.open(path.name, flags, 0o600, dir_fd=directory)
            with os.fdopen(fd, 'wb') as retained:
                os.fchmod(retained.fileno(), 0o600)
                retained.write(data)
                retained.flush()
                os.fsync(retained.fileno())
            os.fsync(directory)
    except FileExistsError as error:
        raise ValueError('Launch handoff already exists for this issued WorkOrder candidate') from error


def _launch_claim_source(state, request):
    selected = selected_request(request)
    if (state.get('request') != selected or not state.get('requestArtifact') or state.get('suppliedReview') or
            any(state.get(key) is not None for key in ('actualLaunch', 'semanticResult', 'submission',
                                                      'deliveryClarification', 'observed'))):
        raise ValueError('Launch claim requires the exact artifact-backed Request without a collected result')
    state = restore(state, request)
    artifact = Path(state['requestArtifact'])
    if (not artifact.is_absolute() or artifact.is_symlink() or not artifact.is_file() or
            selected_request(json.loads(artifact.read_text(encoding='utf-8'))) != selected):
        raise ValueError('Launch claim requires the exact accessible retained public Request artifact')
    return state


def _match_prepared_launch(state, full):
    resolved = state['resolved']
    available = dict(resolved['concrete'], availability='available', source=resolved['source'])
    replay = resolve(dict(state, status='READY', launch=None), [available])
    if replay['launch'] != full or replay['routeSelection'] != state['routeSelection']:
        raise ValueError('Launch claim contradicts the exact prepared instructions or selected route')


def _save_launch_handoff(state, full, interruption):
    path = _launch_handoff_path(state, started_retry=_modern_interruption(interruption))
    launch = _handoff_launch(state, path, full, interruption)
    _write_launch_handoff(path, full['message'].encode('utf-8'))
    state['launchHandoff'] = dict(path=str(path), fullLaunch=full, interruption=copy.deepcopy(interruption))
    state['launch'] = launch
    return state


def _claim_launch(state, request, interruption):
    if (state.get('status') != 'PREPARED' or any(state.get(key) is not None for key in (
            'launchHandoff', 'launchReturn', 'executorIdentity'))):
        raise ValueError('Launch claim requires PREPARED work without a launch or prior claim')
    state = _launch_claim_source(state, request)
    _launch_worktree(state, require_clean=_launch_retry_start(state, interruption) is not None)
    full = state['launch']
    _match_prepared_launch(state, full)
    if interruption is not None:
        _interrupted_launch_identity(state, full, interruption)
    return _save_launch_handoff(state, full, interruption)


def claim_launch(state, request):
    """Claim one fresh artifact-backed launch and retain all its prepared instructions."""
    return _claim_launch(state, request, None)


def retry_interrupted_launch(state, request, stop):
    """Claim the bounded successor to one recorded, confirmed interruption."""
    if not isinstance(stop, dict) or not state.get('pinnedWork'):
        raise ValueError('Recovery requires the recorded stop for the original pinned WorkOrder')
    schema = stop.get('schemaVersion')
    if schema in (MISDIRECTED_LAUNCH_SCHEMA, REVIEW_NONSTART_SCHEMA, REPAIR_NONSTART_SCHEMA):
        handoff = state.get('launchHandoff')
        if (state.get('status') != 'PREPARED' or not isinstance(handoff, dict) or
                handoff.get('interruption') is not None or 'nameCollision' in handoff or
                _launch_retry_start(state, None) is not None or
                state.get('launchReturn') or state.get('executorIdentity') or
                request.get('availability') != 'available'):
            raise ValueError('A pending claim and fresh retained detail are required')
        state = _launch_claim_source(state, request)
        full = _retained_launch_handoff(state)
        _match_prepared_launch(state, full)
        interruption = dict(stop=stop)
        _interrupted_launch_identity(state, full, interruption)
        if schema == REVIEW_NONSTART_SCHEMA:
            _launch_worktree(state, staged_candidate=_review_recovery_candidate(state, request))
        elif schema == REPAIR_NONSTART_SCHEMA:
            _launch_worktree(state, staged_candidate=_reviewed_repair_candidate(state))
        else:
            _launch_worktree(state, prior_status=stop['record']['worktreeStatus'])
        return _save_launch_handoff(state, full, interruption)
    if stop.get('schemaVersion') != INTERRUPTED_LAUNCH_SCHEMA:
        if set(stop) != {'continuationId', 'firstLaunch', 'secondLaunch', 'worktreeStatus', 'nativeSubmission'}:
            raise ValueError('Recovery requires the exact saved legacy stop fields')
        return _claim_launch(state, request, stop)
    handoff = state.get('launchHandoff')
    if (state.get('status') != 'STARTED' or not isinstance(handoff, dict) or not state.get('launchReturn') or
            handoff.get('interruption') is not None or 'nameCollision' in handoff or
            _launch_retry_start(state, None) is not None):
        raise ValueError('Recovery requires the initial claimed STARTED work without a prior recovery')
    state = _launch_claim_source(state, request)
    full = handoff['fullLaunch']
    interruption = dict(stop=stop, actualArguments=state['launch'], toolResult=state['launchReturn'])
    if _interrupted_launch_identity(state, full, interruption) != state.get('executorIdentity'):
        raise ValueError('Retained executor contradicts the confirmed interrupted launch')
    _launch_worktree(state, require_clean=True)
    _match_prepared_launch(state, full)
    for key in ('launchReturn', 'executorIdentity', 'observed'):
        state.pop(key, None)
    state['status'] = 'PREPARED'
    return _save_launch_handoff(state, full, interruption)


def _validate_name_collision(state, full, stop):
    issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
    original_path = _launch_handoff_path(state)
    if (not isinstance(stop, dict) or set(stop) != {'continuationId', 'expectedRevision',
            'actualArguments', 'toolResult', 'executionStarted', 'occupantIdentity',
            'confirmedOccupantStatus', 'nativeSubmission'} or
            stop['continuationId'] != alias(issued, 'continuationId', 'continuation_id') or
            stop['expectedRevision'] != alias(issued, 'expectedRevision', 'expected_revision') or
            stop['actualArguments'] != _handoff_arguments(state, original_path, full) or
            stop['executionStarted'] is not False or stop['nativeSubmission'] != 'none' or
            stop['confirmedOccupantStatus'] not in ('completed', 'interrupted') or
            not isinstance(stop['occupantIdentity'], str) or
            not re.fullmatch(r'/(?:[A-Za-z0-9_]+/)*' + re.escape(full['task_name']), stop['occupantIdentity']) or
            stop['toolResult'] != f"agent path `{stop['occupantIdentity']}` already exists"):
        raise ValueError('Recovery requires the exact unstarted name collision and a confirmed ended occupant')


def retry_launch_name_collision(state, request, stop):
    """Claim one successor to a rejected ImplementStep handoff without adopting its occupant."""
    handoff = state.get('launchHandoff')
    if (state.get('status') != 'PREPARED' or not state.get('pinnedWork') or
            state['request']['work']['kind'] != 'ImplementStep' or not isinstance(handoff, dict) or
            handoff.get('interruption') is not None or 'nameCollision' in handoff or
            state.get('launchReturn') is not None or state.get('executorIdentity') is not None or
            _launch_retry_start(state, None) is not None):
        raise ValueError('Name collision recovery requires the initial claimed, unstarted ImplementStep')
    state = _launch_claim_source(state, request)
    full = state['launchHandoff']['fullLaunch']
    _validate_name_collision(state, full, stop)
    _launch_worktree(state, collision=True)
    _match_prepared_launch(state, full)
    path = _launch_handoff_path(state, started_retry=True)
    _write_launch_handoff(path, full['message'].encode('utf-8'))
    state['launchHandoff'].update(path=str(path), nameCollision=copy.deepcopy(stop))
    state['launch'] = _handoff_arguments(state, path, full, 2)
    return state


def _retained_launch_handoff(state):
    handoff = state['launchHandoff']
    if not isinstance(handoff, dict) or set(handoff) - {'nameCollision'} != {'path', 'fullLaunch', 'interruption'}:
        raise ValueError('Retained launch handoff is incomplete')
    collision = 'nameCollision' in handoff
    path = _launch_handoff_path(state, started_retry=collision or _modern_interruption(handoff['interruption']))
    full = handoff['fullLaunch']
    if (handoff['path'] != str(path) or not isinstance(handoff['fullLaunch'], dict) or
            not isinstance(handoff['fullLaunch'].get('message'), str) or not handoff['fullLaunch']['message'] or
            not isinstance(handoff['fullLaunch'].get('task_name'), str) or
            state['launch'] != (_handoff_arguments(state, path, full, 2) if collision else
                                _handoff_launch(state, path, full, handoff['interruption']))):
        raise ValueError('Retained launch differs from its exact generated handoff')
    if collision:
        if handoff['interruption'] is not None:
            raise ValueError('An unstarted name collision cannot also be a started interruption')
        _validate_name_collision(state, full, handoff['nameCollision'])
    if handoff['interruption'] is not None:
        _interrupted_launch_identity(state, full, handoff['interruption'])
    if state['status'] != 'PREPARED':
        return full
    expected = full['message'].encode('utf-8')
    try:
        with ExitStack() as close:
            directory = _launch_handoff_directory(path, close)
            fd = os.open(path.name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
            with os.fdopen(fd, 'rb') as retained:
                info = os.fstat(retained.fileno())
                if (not stat.S_ISREG(info.st_mode) or info.st_nlink != 1 or stat.S_IMODE(info.st_mode) != 0o600 or
                        retained.read(len(expected) + 1) != expected):
                    raise ValueError('Retained launch handoff no longer contains its exact private instructions')
    except OSError as error:
        raise ValueError('Retained launch handoff is inaccessible') from error
    return full


def _require_active_launch(state):
    handoff = state.get('launchHandoff')
    if (not handoff or handoff.get('interruption') is not None or 'nameCollision' in handoff or
            _launch_retry_start(state, None) is not None or
            not state.get('pinnedWork')):
        return
    path = _launch_handoff_path(state, started_retry=True)
    try:
        with ExitStack() as close:
            directory = _launch_handoff_directory(path, close)
            os.stat(path.name, dir_fd=directory, follow_symlinks=False)
    except FileNotFoundError:
        return
    raise ValueError('This launch has an already claimed successor')


def attach_subscription_capabilities(exchange, capabilities):
    """Attach already returned caller capability facts; never query a model."""
    if (not isinstance(exchange, dict) or exchange.get('schema') != 'codex.caller-tool-exchange.v1' or
            not isinstance(capabilities, list) or not capabilities or len(capabilities) > 128):
        raise ValueError('Actual weekly exchange and capability observations are required')
    for fact in capabilities:
        if (not isinstance(fact, dict) or set(fact) != {'model', 'effort', 'availability', 'source'} or
                any(not isinstance(fact[k], str) or not fact[k].strip() or fact[k] != fact[k].strip()
                    for k in fact) or fact['availability'] not in ('available', 'unavailable', 'unknown')):
            raise ValueError('Capability observation is incomplete or unsupported')
    result = copy.deepcopy(exchange)
    if 'capabilityObservations' in result:
        raise ValueError('Existing capability observations cannot be replaced')
    result['capabilityObservations'] = copy.deepcopy(capabilities)
    return result


def prepare_subscription_design(ack, pending, weekly, now, launch, consumed_claims):
    """Pure preparation from a fresh native claim and a current verified weekly observation.

    The caller must retain the returned consumed-claim ledger atomically with this
    state before launching. No provider, workflow, or process is invoked here.
    """
    keys = {'schemaVersion', 'status', 'sessionId', 'strategyReference', 'attemptIdentity',
            'sourceRevision', 'pendingRevision', 'claimRevision', 'callerIdentity', 'participantIdentity', 'designInput'}
    if not isinstance(ack, dict) or set(ack) != keys or any(not isinstance(ack[k], str) or not ack[k] for k in keys):
        raise ValueError('A complete native claim acknowledgement is required')
    if ack['schemaVersion'] != 'sm-workflow.strategic-claim-ack.v1' or ack['status'] != 'claimed':
        raise ValueError('Claim acknowledgement is not fresh')
    if not isinstance(pending, dict) or any(pending.get(k) != ack[k] for k in (
            'sessionId', 'strategyReference', 'attemptIdentity', 'sourceRevision', 'callerIdentity')):
        raise ValueError('Claim crosses the pending intent or caller')
    if (pending.get('currentRevision') != ack['claimRevision'] or not ack['pendingRevision'].isdigit() or
            not ack['claimRevision'].isdigit() or int(ack['claimRevision']) != int(ack['pendingRevision']) + 1 or
            not ack['sourceRevision'].isdigit() or int(ack['pendingRevision']) != int(ack['sourceRevision']) + 1):
        raise ValueError('Claim is stale or crosses its native frontier')
    continuation = pending.get('continuation')
    expected = pending.get('expectedRevision')
    if (not isinstance(continuation, str) or not continuation or not isinstance(expected, str) or
            not expected.isdigit() or int(expected) != int(ack['claimRevision']) + 2 or
            ack['attemptIdentity'] != continuation + ':strategic-design:' + expected):
        raise ValueError('Claim does not bind the prospective result identity')
    if not isinstance(consumed_claims, list) or any(not isinstance(x, str) or not x for x in consumed_claims):
        raise ValueError('Retained consumed-claim ledger is required')
    claim_id = ack['strategyReference'] + '@' + ack['claimRevision']
    if claim_id in consumed_claims:
        raise ValueError('Claim was already consumed')
    if (not isinstance(weekly, dict) or weekly.get('verified') is not True or weekly.get('eligible') is not True or
            not isinstance(weekly.get('reference'), str) or not weekly['reference'] or
            isinstance(now, bool) or not isinstance(now, int) or
            any(isinstance(weekly.get(k), bool) or not isinstance(weekly.get(k), (int, float)) for k in
                ('observedAt', 'resetAt', 'maximumAge', 'utilization', 'ceiling'))):
        raise ValueError('An attributable verified weekly observation is required')
    if not (0 <= now - weekly['observedAt'] <= weekly['maximumAge'] and now < weekly['resetAt'] and
            0 <= weekly['utilization'] < weekly['ceiling'] <= 1):
        raise ValueError('Weekly subscription observation is stale, exhausted or invalid')
    try:
        design = json.loads(ack['designInput'])
    except (TypeError, ValueError) as error:
        raise ValueError('Claim has no valid bounded design input') from error
    if (not isinstance(design, dict) or design.get('schema') != 'sm-workflow.subscription-design-input.v1' or
            design.get('session') != ack['sessionId'] or design.get('attempt') != ack['attemptIdentity'] or
            not isinstance(launch, dict) or ack['designInput'] not in launch.get('message', '')):
        raise ValueError('Launch must contain the exact current claimed design input')
    if ('reasoningEffort' in design and
            (not isinstance(design['reasoningEffort'], str) or not design['reasoningEffort'] or
             launch.get('reasoning_effort') != design['reasoningEffort'])):
        raise ValueError('Launch must use the reasoning effort selected for the claimed design')
    model = pending.get('model')
    if (not isinstance(model, str) or not re.fullmatch(r'gpt-[0-9]+(?:\.[0-9]+)?-sol', model) or
            not isinstance(launch, dict) or launch.get('model') != model or
            pending.get('entitlement') != 'codex-subscription'):
        raise ValueError('A bound subscription Sol launch is required')
    return {'schema': 'sm-workflow.subscription-design-dispatch.v1', 'status': 'PREPARED',
            'claim': copy.deepcopy(ack), 'pending': copy.deepcopy(pending), 'weekly': copy.deepcopy(weekly),
            'launch': copy.deepcopy(launch), 'consumedClaims': [*consumed_claims, claim_id]}


def subscription_prepare(ack, pending, weekly, now, launch, evidence_directory):
    """Durably consume a native claim before exposing its launch arguments.

    An existing or partially written record is never retried. The supplied task
    evidence directory must already exist; this does not spawn any process.
    """
    prepared = prepare_subscription_design(ack, pending, weekly, now, launch, [])
    return _capture_native_claim(prepared, ack, evidence_directory, 'subscription-claim-',
                                 'sm-workflow.subscription-claim-consumption.v1')


PHASE_DESIGN_CLAIM_SCHEMA = 'sm-workflow.phase-design-claim-consumption.v1'
PHASE_DESIGN_CAPTURE_SCHEMA = 'sm-workflow.phase-design-caller-capture.v1'
PHASE_DESIGN_EVIDENCE_MAX = 512 * 1024


def _native_record_bytes(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True,
                      separators=(',', ':'), allow_nan=False).encode('utf-8')


def _native_claim_identity(ack):
    return {key: ack[key] for key in ('sessionId', 'strategyReference', 'attemptIdentity', 'claimRevision')}


def _native_claim_bytes(schema, identity, state):
    return _native_record_bytes({'schema': schema, 'claimIdentity': identity, 'state': state})


def _write_private_capture(directory, filename, data):
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW
    fd = os.open(filename, flags, 0o600, dir_fd=directory)
    with os.fdopen(fd, 'wb') as retained:
        os.fchmod(retained.fileno(), 0o600)
        retained.write(data)
        retained.flush()
        os.fsync(retained.fileno())
    os.fsync(directory)


def _capture_native_claim(prepared, ack, evidence_directory, prefix, schema):
    """Exclusive, durable capture shared by distinct versioned native claims."""
    if not isinstance(evidence_directory, str) or not evidence_directory:
        raise ValueError('An existing task evidence directory is required')
    identity = _native_claim_identity(ack)
    digest = hashlib.sha256(_native_record_bytes(identity)).hexdigest()
    filename = prefix + digest + '.json'
    data = _native_claim_bytes(schema, identity, prepared)
    if schema.startswith('sm-workflow.phase-design-') and len(data) > PHASE_DESIGN_EVIDENCE_MAX:
        raise ValueError('Oversized native claim/capture record')

    with ExitStack() as close:
        if schema == PHASE_DESIGN_CLAIM_SCHEMA:
            path = _phase_design_evidence_path(evidence_directory, filename)
            directory_fd = _launch_handoff_directory(path, close)
        else:
            directory_fd = os.open(evidence_directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            close.callback(os.close, directory_fd)
        if not stat.S_ISDIR(os.fstat(directory_fd).st_mode):
            raise ValueError('Task evidence location is not a directory')
        try:
            _write_private_capture(directory_fd, filename, data)
        except FileExistsError as e:
            raise ValueError('Claim record already exists; launch cannot be repeated') from e
    return {'state': prepared, 'claimRecord': filename, 'claimDigest': digest,
            'launch': copy.deepcopy(prepared.get('launch'))}


def _phase_native_fields(value, fields, exact=False):
    if not isinstance(value, dict):
        raise ValueError('Phase native fields require an object')
    accepted = set()
    result = {}
    for name in fields:
        snake = re.sub(r'(?<!^)(?=[A-Z])', '_', name).lower()
        accepted.update((name, snake))
        result[name] = alias(value, name, snake)
    if exact and set(value) - accepted:
        raise ValueError('Unexpected Phase native claim fields')
    return result


def _phase_design_prepared_state(ack, launch):
    fields = {'schemaVersion', 'status', 'sessionId', 'strategyReference', 'attemptIdentity',
              'sourceRevision', 'pendingRevision', 'claimRevision', 'callerIdentity', 'participantIdentity', 'designInput'}
    ack = _phase_native_fields(ack, fields, exact=True)
    if (any(not isinstance(ack[k], str) or not ack[k].strip() for k in fields) or
            ack['schemaVersion'] != 'sm-workflow.phase-design-claim-ack.v1' or ack['status'] != 'claimed'):
        raise ValueError('A complete actual native Phase claim acknowledgement is required')
    if (any(not ack[k].isdigit() for k in ('sourceRevision', 'pendingRevision', 'claimRevision')) or
            int(ack['claimRevision']) != int(ack['pendingRevision']) + 1 or
            int(ack['pendingRevision']) != int(ack['sourceRevision']) + 2):
        raise ValueError('Phase claim is stale or crosses the current native intent')
    design = json.loads(ack['designInput'])
    if (not isinstance(design, dict) or design.get('schema') != 'sm-workflow.phase-design-input.v1' or
            not isinstance(launch, dict) or not isinstance(launch.get('message'), str) or
            ack['designInput'] not in launch['message'] or
            not launch_field_matches(launch, 'model', design.get('model')) or
            not launch_field_matches(launch, 'reasoning_effort', design.get('reasoningEffort')) or
            not isinstance(design.get('binding'), dict) or design['binding'].get('session') != ack['sessionId']):
        raise ValueError('Launch must contain the exact claimed Phase input and selected model')
    captured = codex_launch_preference(design)
    if captured is None and not (design.get('model') and design.get('reasoningEffort')):
        raise ValueError('Legacy Phase claim requires both selected launch fields')
    if captured is not None and captured != {'model': design.get('model'), 'effort': design.get('reasoningEffort')}:
        raise ValueError('Phase claim preferences differ from its captured launch')
    return {'schema': 'sm-workflow.phase-design-dispatch.v1', 'status': 'PREPARED',
            'claim': copy.deepcopy(ack), 'launch': copy.deepcopy(launch)}


def _require_phase_design_current(ack, current):
    current = _phase_native_fields(current, {'schema', 'disposition', 'sessionId', 'strategyReference',
                                            'attemptIdentity', 'sourceRevision', 'callerIdentity', 'pendingRevision'})
    if (current['schema'] != 'sm-workflow.phase-design-state.v1' or current['disposition'] != 'caller-claimed' or
            any(current[key] != ack[key] for key in ('sessionId', 'strategyReference', 'attemptIdentity',
                                                     'sourceRevision', 'callerIdentity')) or
            current['pendingRevision'] != ack['claimRevision']):
        raise ValueError('Phase claim is stale or crosses the current native intent')


def _phase_design_evidence_path(directory, filename):
    if not isinstance(directory, str) or not directory:
        raise ValueError('An existing absolute Phase task evidence directory is required')
    root = Path(directory)
    if root.anchor != '/' or str(root) != directory or '..' in root.parts:
        raise ValueError('An existing absolute Phase task evidence directory is required')
    return root / filename


def _read_phase_design_private_file(directory, filename):
    fd = os.open(filename, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
    with os.fdopen(fd, 'rb') as retained:
        info = os.fstat(retained.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1 or stat.S_IMODE(info.st_mode) != 0o600:
            raise ValueError('Phase design evidence must be a private regular file')
        data = retained.read(PHASE_DESIGN_EVIDENCE_MAX + 1)
        if len(data) > PHASE_DESIGN_EVIDENCE_MAX:
            raise ValueError('Oversized Phase design evidence')
        return data


def _phase_design_short_launch(path, full_launch):
    message = ('Read the complete issued instructions from this exact handoff file before taking any other action: ' +
               json.dumps(str(path), ensure_ascii=False) +
               '. Read it in full and follow it exactly. This is read-only work. Do not edit files.')
    return dict(full_launch, message=message)


def phase_design_prepare(ack, current, launch, evidence_directory):
    """Prepare one caller design; no tool/provider is called by this adapter."""
    state = _phase_design_prepared_state(ack, launch)
    _require_phase_design_current(state['claim'], current)
    prepared = _capture_native_claim(state, state['claim'], evidence_directory, 'phase-design-claim-',
                                     PHASE_DESIGN_CLAIM_SCHEMA)
    return phase_design_handoff(prepared, current, evidence_directory)


def phase_design_handoff(prepared, current, evidence_directory):
    """Replace the transport of a retained, independently confirmed unsent claim."""
    if (not isinstance(prepared, dict) or set(prepared) != {'state', 'claimRecord', 'claimDigest', 'launch'} or
            not isinstance(prepared['state'], dict)):
        raise ValueError('The exact retained Phase design preparation is required')
    state = prepared['state']
    legacy = _phase_design_prepared_state(state.get('claim'), state.get('launch'))
    if (_native_record_bytes(state) != _native_record_bytes(legacy) or
            _native_record_bytes(prepared['launch']) != _native_record_bytes(legacy['launch'])):
        raise ValueError('Phase design handoff requires one PREPARED claim without execution fields')
    _require_phase_design_current(legacy['claim'], current)
    identity = _native_claim_identity(legacy['claim'])
    digest = hashlib.sha256(_native_record_bytes(identity)).hexdigest()
    claim_record = 'phase-design-claim-' + digest + '.json'
    if prepared['claimDigest'] != digest or prepared['claimRecord'] != claim_record:
        raise ValueError('Phase design handoff crosses its retained claim reference')
    path = _phase_design_evidence_path(evidence_directory, 'phase-design-handoff-' + digest + '.txt')
    instructions = legacy['launch']['message'].encode('utf-8')
    with ExitStack() as close:
        directory = _launch_handoff_directory(path, close)
        retained = _read_phase_design_private_file(directory, claim_record)
        if retained != _native_claim_bytes(PHASE_DESIGN_CLAIM_SCHEMA, identity, legacy):
            raise ValueError('Phase design handoff differs from the exact retained claim record')
        try:
            _write_private_capture(directory, path.name, instructions)
        except FileExistsError as error:
            raise ValueError('Phase design handoff already exists for this claim') from error
    handoff = {'path': str(path), 'sha256': hashlib.sha256(instructions).hexdigest(),
               'claimRecord': claim_record, 'claimDigest': digest}
    launch = _phase_design_short_launch(path, legacy['launch'])
    return dict(prepared, state=dict(legacy, launch=launch, designHandoff=handoff), launch=copy.deepcopy(launch))


def _retained_phase_design_handoff(state):
    handoff = state['designHandoff']
    if (not isinstance(handoff, dict) or set(handoff) != {'path', 'sha256', 'claimRecord', 'claimDigest'} or
            not isinstance(handoff['path'], str)):
        raise ValueError('Retained Phase design handoff is incomplete')
    identity = _native_claim_identity(state['claim'])
    digest = hashlib.sha256(_native_record_bytes(identity)).hexdigest()
    claim_record = 'phase-design-claim-' + digest + '.json'
    path = _phase_design_evidence_path(str(Path(handoff['path']).parent), 'phase-design-handoff-' + digest + '.txt')
    if handoff['claimDigest'] != digest or handoff['claimRecord'] != claim_record or handoff['path'] != str(path):
        raise ValueError('Retained Phase design handoff crosses its claim reference')
    with ExitStack() as close:
        directory = _launch_handoff_directory(path, close)
        retained = _read_phase_design_private_file(directory, claim_record)
        envelope = json.loads(retained)
        if not isinstance(envelope, dict) or not isinstance(envelope.get('state'), dict):
            raise ValueError('Retained Phase design claim record is incomplete')
        legacy = _phase_design_prepared_state(state['claim'], envelope['state'].get('launch'))
        instructions = _read_phase_design_private_file(directory, path.name)
    if (retained != _native_claim_bytes(PHASE_DESIGN_CLAIM_SCHEMA, identity, legacy) or
            instructions != legacy['launch']['message'].encode('utf-8') or
            handoff['sha256'] != hashlib.sha256(instructions).hexdigest() or
            _native_record_bytes(state['launch']) != _native_record_bytes(_phase_design_short_launch(path, legacy['launch']))):
        raise ValueError('Retained Phase design handoff differs from its exact prepared instructions')
    return {'path': str(path), 'sha256': handoff['sha256']}


def phase_design_launched(state, arguments, result):
    if (not isinstance(state, dict) or set(state) - {'schema', 'status', 'claim', 'launch', 'designHandoff'} or
            state.get('schema') != 'sm-workflow.phase-design-dispatch.v1' or
            state.get('status') != 'PREPARED' or not phase_design_launch_matches(state, arguments)):
        raise ValueError('Actual Phase launch must match its single prepared claim')
    identity = launch_identity(result)
    return dict(copy.deepcopy(state), status='STARTED', actualLaunch=copy.deepcopy(arguments),
                launchReturn=copy.deepcopy(result), executorIdentity=identity)


def phase_design_launch_matches(state, actual):
    expected = state.get('launch')
    if 'designHandoff' in state:
        _retained_phase_design_handoff(state)
        return isinstance(actual, dict) and _native_record_bytes(actual) == _native_record_bytes(expected)
    if not isinstance(actual, dict) or not isinstance(expected, dict):
        return False
    claim = state.get('claim')
    claimed = claim.get('designInput') if isinstance(claim, dict) else None
    prepared_message = expected.get('message')
    if not isinstance(claimed, str) or not claimed or not isinstance(prepared_message, str) or claimed not in prepared_message:
        return False
    if actual == expected:
        return True
    if {k: v for k, v in actual.items() if k != 'message'} != {k: v for k, v in expected.items() if k != 'message'}:
        return False
    message = actual.get('message')
    if not isinstance(message, str) or not prepared_message.endswith(claimed):
        return False
    prefix = prepared_message[:-len(claimed)]
    if not message.startswith(prefix):
        return False
    # Subagent tool arguments can serialize the appended JSON with different
    # whitespace. Keep the actual prompt and compare the complete design data.
    try:
        return canonical_phase_prompt(message[len(prefix):]) == canonical_phase_prompt(claimed)
    except (TypeError, ValueError):
        return False


def canonical_phase_prompt(value):
    def unique(pairs):
        result = dict(pairs)
        if len(result) != len(pairs):
            raise ValueError('Duplicate Phase design prompt field')
        return result
    return json.dumps(json.loads(value, object_pairs_hook=unique), sort_keys=True, allow_nan=False, separators=(',', ':'))


def phase_design_capture(state, terminal, observed, evidence_directory):
    """Retain exact caller-observed returns, without asserting provider signatures.

    observed model/entitlement may be absent. They are never filled from launch
    selection. A partial or existing artifact is never replaced or replayed.
    """
    if (state.get('schema') != 'sm-workflow.phase-design-dispatch.v1' or state.get('status') != 'STARTED' or
            not isinstance(terminal, dict) or not isinstance(observed, dict)):
        raise ValueError('Actual started Phase attempt and separate terminal/model observations are required')
    execution = launch_identity(state.get('launchReturn'))
    if (terminal.get('executorIdentity') != execution or observed.get('executorIdentity') != execution or
            terminal.get('status') not in ('completed', 'unknown', 'failed') or
            not isinstance(terminal.get('resultBytes'), str)):
        raise ValueError('Phase terminal return crosses its launched execution or lacks exact bytes')
    ack = state['claim']
    observation = {'schema': 'sm-workflow.phase-design-observation.v1',
        'callerIdentity': ack['callerIdentity'], 'participantIdentity': ack['participantIdentity'],
        'request': ack['strategyReference'], 'work': ack['attemptIdentity'],
        'outcome': 'completed' if terminal['status'] == 'completed' else 'unknown',
        'rawObservation': {'launchReturn': copy.deepcopy(state['launchReturn']), 'terminalReturn': copy.deepcopy(terminal),
                           'observed': copy.deepcopy(observed), 'designBytes': terminal['resultBytes']}}
    if state.get('actualLaunch') is not None:
        observation['rawObservation']['actualLaunch'] = copy.deepcopy(state['actualLaunch'])
    if 'designHandoff' in state:
        handoff = _retained_phase_design_handoff(state)
        if (state.get('executorIdentity') != execution or
                _native_record_bytes(state.get('actualLaunch')) != _native_record_bytes(state.get('launch'))):
            raise ValueError('Phase terminal capture lacks its exact observed handoff launch')
        observation['rawObservation']['designHandoff'] = handoff
    evidence = dict({k: ack[k] for k in ('sessionId', 'strategyReference', 'attemptIdentity', 'sourceRevision',
                                         'pendingRevision', 'claimRevision', 'callerIdentity', 'participantIdentity')},
        schema='sm-workflow.phase-design-caller-evidence.v1', provenance='project-caller-observed',
        adapter='goal-phase-dispatch.phase-design.v1', observation=observation)
    if len(_native_record_bytes(evidence)) > PHASE_DESIGN_EVIDENCE_MAX:
        raise ValueError('Bounded Phase caller evidence exceeds 512 KiB')
    # Same exclusive writer as native claim capture; bytes are retained inside
    # its state envelope, so use the exact envelope digest for Resource admission.
    captured = _capture_native_claim(evidence, ack, evidence_directory, 'phase-design-result-', PHASE_DESIGN_CAPTURE_SCHEMA)
    path = (Path(evidence_directory) / captured['claimRecord']).absolute()
    exact = _native_claim_bytes(PHASE_DESIGN_CAPTURE_SCHEMA, _native_claim_identity(ack), evidence)
    return {'schema': 'sm-workflow.phase-design-caller-resource.v1', 'resource': path.as_uri(),
            'sha256': hashlib.sha256(exact).hexdigest()}


def subscription_design_launched(state, arguments, result):
    if state.get('schema') != 'sm-workflow.subscription-design-dispatch.v1' or state.get('status') != 'PREPARED' or arguments != state.get('launch'):
        raise ValueError('Actual launch must match the single prepared claim')
    worker = launch_identity(result)
    returned = copy.deepcopy(state)
    returned.update(status='STARTED', launchReturn=copy.deepcopy(result), executorIdentity=worker)
    return returned


def subscription_design_receipt(state, worker, terminal, directive_bytes, observed=None):
    """Preserve the caller's real return; selected model is never an observation."""
    if state.get('status') not in ('STARTED', 'UNCERTAIN') or worker != launch_identity(state.get('launchReturn')):
        raise ValueError('Receipt requires the actual launched identity')
    if not isinstance(terminal, str) or not terminal or (observed is not None and not isinstance(observed, dict)):
        raise ValueError('A terminal reference and optional separate observation are required')
    if directive_bytes is None:
        outcome = 'unknown'
    else:
        if not isinstance(directive_bytes, str) or not directive_bytes:
            raise ValueError('Directive must be the exact returned bytes as text')
        try:
            value = json.loads(directive_bytes)
            outcome = 'completed' if isinstance(value, dict) else 'invalid'
        except (ValueError, TypeError):
            outcome = 'invalid'
    ack, pending = state['claim'], state['pending']
    return {'schema': 'sm-workflow.subscription-caller-receipt.v1', 'session': ack['sessionId'],
            'continuation': pending['continuation'], 'expectedRevision': pending['expectedRevision'],
            'attempt': ack['attemptIdentity'], 'callerIdentity': ack['callerIdentity'],
            'launchIdentity': worker, 'terminalIdentity': terminal, 'outcome': outcome,
            'rawObservation': {'launchReturn': copy.deepcopy(state['launchReturn']),
                'directiveBytes': directive_bytes, 'observed': copy.deepcopy(observed)}}


def _observes_codex_opportunity(transition):
    @wraps(transition)
    def observed(state, *args, **kwargs):
        advanced = transition(state, *args, **kwargs)
        _record_codex_opportunity_transition(transition.__name__, state, advanced)
        return advanced
    return observed


@_observes_codex_opportunity
def launched(state, arguments, result):
    """Bind the actual successful start tool return. Provider identity stays unknown."""
    if state['status'] != 'PREPARED' or arguments != state['launch']:
        raise ValueError('Actual launch arguments and returned agent identity are required')
    identity = launch_identity(result)
    if state.get('launchHandoff') is not None:
        _retained_launch_handoff(state)
        _require_active_launch(state)
        if identity.rsplit('/', 1)[-1] != arguments['task_name']:
            raise ValueError('Actual returned canonical task differs from the claimed launch')
    if state.get('suppliedReview'):
        issued = alias(state['request'], 'issuedWorkContext', 'issued_work_context')
        disposition = alias(issued, 'executionRequirement', 'execution_requirement')['disposition']
        if identity == alias(disposition, 'originContextIdentity', 'origin_context_identity'):
            raise ValueError('Independent review requires a distinct actual executor context')
    state = copy.deepcopy(state)
    state['status'] = 'STARTED'
    state['launchReturn'] = copy.deepcopy(result)
    state['executorIdentity'] = identity
    state['observed'] = None
    return state


def _delivery_acceptance(state):
    request = state['request']
    return (request['work'].get('kind') == 'DeliveryAcceptance' and
            alias(request, 'resultType', 'result_type') == 'DelegateTaskWorkResult')


def _delivery_launch_arguments(state, arguments):
    prepared = state.get('launch')
    return (_delivery_acceptance(state) and state.get('launchHandoff') is None and isinstance(prepared, dict) and
            isinstance(prepared.get('message'), str) and not prepared['message'].endswith(DELIVERY_READ_ONLY) and
            not prepared['message'].endswith(DELIVERY_UNRESOLVED) and
            arguments == dict(prepared, message=prepared['message'] + DELIVERY_READ_ONLY))


def recover_delivery_launch(state, request, arguments, result):
    """Retain an already observed launch with the historical read-only sentence."""
    restored = restore(state, request)
    if (restored['status'] != 'PREPARED' or restored.get('launchReturn') is not None or
            restored.get('actualLaunch') is not None or not _delivery_launch_arguments(restored, arguments)):
        raise ValueError('Delivery recovery requires the prepared launch with only the read-only instruction appended')
    issued = alias(restored['request'], 'issuedWorkContext', 'issued_work_context')
    disposition = alias(issued, 'executionRequirement', 'execution_requirement')['disposition']
    identity = launch_identity(result)
    origin = alias(disposition, 'originContextIdentity', 'origin_context_identity')
    if (disposition.get('placement') != 'DELEGATED' or not origin or identity == origin or
            identity.rsplit('/', 1)[-1] != arguments['task_name']):
        raise ValueError('Delivery recovery requires the actual delegated executor of this prepared launch')
    retained = launched(restored, restored['launch'], result)
    retained['actualLaunch'] = copy.deepcopy(arguments)
    return retained


@_observes_codex_opportunity
def rejected(state, arguments, rejection, capabilities):
    """Only an explicit model/effort absence proving no execution permits the next edge."""
    if state['status'] != 'PREPARED' or arguments != state['launch']:
        raise ValueError('Rejection must bind the prepared launch')
    if state.get('launchHandoff') is not None:
        _retained_launch_handoff(state)
        _require_active_launch(state)
    state = copy.deepcopy(state)
    state['rejection'] = copy.deepcopy(rejection)
    handoff = state.get('launchHandoff') or {}
    if ('nameCollision' in handoff or rejection.get('kind') != 'model-effort-unavailable' or
            rejection.get('executionStarted') is not False or not rejection.get('source')):
        state['status'] = 'STOPPED'
        return state
    attempt = dict(candidate=state['resolved']['candidate'], concrete=state['resolved']['concrete'],
                   status='UNAVAILABLE', executionStarted=False, reason=rejection)
    if handoff.get('interruption') is not None:
        attempt['interruptedLaunch'] = dict(fullLaunch=handoff['fullLaunch'], interruption=handoff['interruption'])
    state['attempts'].append(attempt)
    state['launch'] = None
    state.pop('launchHandoff', None)
    state['status'] = 'READY'
    return resolve(state, capabilities)


PUBLIC_RETURN_SCHEMA = 'sm-workflow.public-worker-return.v1'
PUBLIC_RESULT_TYPES = {'GoalPhaseWorkResult', 'GoalTaskWorkResult'}


def project_result(request, value, work_resource=None):
    """Select one public worker return; the native public reader remains authoritative."""
    if not isinstance(request, dict) or request.get('kind') != 'Request' or not isinstance(value, dict):
        raise ValueError('An issued Request and public result object are required')
    def projection_field(value, camel, snake):
        if camel in value and snake in value:
            raise ValueError('Ambiguous projection field aliases: ' + camel)
        return value.get(camel, value.get(snake))

    issued = projection_field(request, 'issuedWorkContext', 'issued_work_context')
    result_type = projection_field(request, 'resultType', 'result_type')
    if result_type is not None and result_type not in PUBLIC_RESULT_TYPES:
        raise ValueError('Unsupported result type')
    if isinstance(issued, dict):
        context_type = projection_field(issued, 'resultType', 'result_type')
        if context_type is not None and context_type != result_type:
            raise ValueError('Issued context result type differs from Request')
    if 'resultResource' in value:
        if value.get('outcome') == 'partial':
            raise ValueError('Return the complete bounded partial progress object; Submit may use a resultResource')
        if (set(value) != {'outcome', 'summary', 'resultType', 'resultResource'}
                or result_type not in PUBLIC_RESULT_TYPES or value['resultType'] != result_type
                or not all(isinstance(value.get(k), str) and value[k].strip() for k in ('outcome', 'summary', 'resultResource'))
                or not value['resultResource'].startswith('file:')):
            raise ValueError('Compact worker result requires its actual typed result Resource')
        return copy.deepcopy(value)
    envelope_keys = {'schemaVersion', 'schema_version', 'payload', 'resultType', 'result_type',
                     'issuedWorkContext', 'issued_work_context', 'workResource', 'work_resource', 'result'}
    if set(value) & envelope_keys:
        if set(value) != {'schemaVersion', 'resultType', 'workResource', 'result'}:
            raise ValueError('Unsupported or ambiguous worker return envelope')
        retained = projection_field(request, 'retainedWork', 'retained_work')
        request_resource = retained.get('resource') if isinstance(retained, dict) else None
        if work_resource is not None and request_resource is not None and work_resource != request_resource:
            raise ValueError('Selected work Resource differs from Request')
        selected_resource = work_resource if work_resource is not None else request_resource
        if (value['schemaVersion'] != PUBLIC_RETURN_SCHEMA or result_type not in PUBLIC_RESULT_TYPES
                or not isinstance(issued, dict) or not issued or context_type != result_type
                or value['resultType'] != result_type
                or not isinstance(selected_resource, str) or not selected_resource.startswith('sm-workflow-work:')
                or value['workResource'] != selected_resource):
            raise ValueError('Worker return schema, type or issued context differs')
        value = value['result']
    if (not isinstance(value, dict) or not isinstance(value.get('outcome'), str)
            or not value['outcome'].strip() or 'dependencyAdmission' in value
            or 'dependency_admission' in value or 'callerRouteObservation' in value
            or 'caller_route_observation' in value or set(value) & envelope_keys):
        raise ValueError('The complete public semantic result is required')
    return copy.deepcopy(value)



def returned_result(request, value):
    """Apply the declared Goal result projection without narrowing other workflows."""
    result_type = alias(request, 'resultType', 'result_type')
    if result_type is None or result_type in PUBLIC_RESULT_TYPES:
        return project_result(request, value)
    if not isinstance(value, dict):
        raise ValueError('The actual typed semantic payload is required')
    return copy.deepcopy(value)


@_observes_codex_opportunity
def complete(state, agent_id, semantic_result, observed=None, resources=None):
    if state['status'] not in ('STARTED', 'UNCERTAIN') or launch_identity(state['launchReturn']) != agent_id:
        raise ValueError('Only the actual launched agent can supply its return')
    _require_active_launch(state)
    if observed is not None and (not isinstance(observed, dict) or observed.get('executorIdentity', agent_id) != agent_id):
        raise ValueError('Execution observation belongs to another agent')
    semantic_result = returned_result(state['request'], semantic_result)
    state = copy.deepcopy(state)
    state.update(status='RETURNED', semanticResult=copy.deepcopy(semantic_result), observed=observed, resources=resources)
    selected = state['resolved']['concrete']
    state['selectionMismatch'] = bool(observed and any(
        selected[k] is not None and observed.get(k) is not None and observed[k] != selected[k] for k in ('model', 'effort')))
    # A semantic decision-needed/DECLINED is a returned result, never availability.
    return state


def _unresolved_delivery_acceptance(state):
    result = state.get('semanticResult') or {}
    return (_delivery_acceptance(state) and result.get('outcome') == 'accept' and
            bool(result.get('unresolvedQuestions')))


def _delivery_clarification_valid(state, clarification):
    if (not isinstance(clarification, dict) or clarification.get('outcome') != 'decision-needed' or
            set(clarification) - {'outcome', 'summary', 'findings', 'conditions', 'unresolvedQuestions'}):
        return False

    def text(value):
        return isinstance(value, str) and value.strip() and not re.search(r'[\x00-\x1f\x7f-\x9f]', value)

    def texts(values):
        return (isinstance(values, list) and len(values) <= 256 and
                all(text(value) for value in values) and len(set(values)) == len(values))

    questions, conditions = clarification.get('unresolvedQuestions'), clarification.get('conditions')
    issued = state['request']['work'].get('state', {}).get('input', {}).get('conditions')
    return (text(clarification.get('summary')) and texts(clarification.get('findings', [])) and
            bool(questions) and texts(questions) and
            isinstance(conditions, list) and all(isinstance(condition, dict) and
                set(condition) == {'identity', 'satisfied', 'detail'} and
                isinstance(condition['satisfied'], bool) and text(condition['detail']) for condition in conditions) and
            [condition.get('identity') for condition in conditions] == issued and
            any(not condition['satisfied'] for condition in conditions))


def clarify_delivery_result(state, agent_id, semantic_result):
    """Retain a second statement from the same executor alongside its raw first return."""
    if (state['status'] != 'RETURNED' or not _unresolved_delivery_acceptance(state) or
            state.get('deliveryClarification') is not None or launch_identity(state['launchReturn']) != agent_id):
        raise ValueError('Delivery clarification requires the original executor and its unresolved return')
    clarification = returned_result(state['request'], semantic_result)
    if not _delivery_clarification_valid(state, clarification):
        raise ValueError('Clarification must return a valid DeliveryAcceptance decision-needed result with an unsettled condition')
    state = copy.deepcopy(state)
    state['deliveryClarification'] = clarification
    return state


@_observes_codex_opportunity
def uncertain(state, agent_id, reason):
    """Retain a lost response after a real start; it cannot select a fallback."""
    if (state.get('status') != 'STARTED' or launch_identity(state.get('launchReturn')) != agent_id
            or not isinstance(reason, str) or not reason.strip()):
        raise ValueError('Uncertainty requires the actual started agent and a reason')
    _require_active_launch(state)
    state = copy.deepcopy(state)
    state.update(status='UNCERTAIN', uncertainty=reason)
    return state


def api_prepare(request, supplied_review, work_resource, attempt_identity, package_path, bounded_task=False):
    """Prepare one API operation; retaining this state is caller-owned."""
    if not isinstance(bounded_task, bool):
        raise ValueError('Bounded API selection must be explicit')
    original = request
    request = selected_request(request)
    if not isinstance(supplied_review, dict) or not isinstance(supplied_review.get('packet'), dict):
        raise ValueError('A ready supplied review package is required')
    packet = supplied_review['packet']
    if review_package(original, packet.get('files'), True, packet.get('completenessSource'),
                      supplied_review.get('limit')) != supplied_review:
        raise ValueError('Supplied package differs from issued review')
    if (work_resource != packet['workResource'] or not isinstance(attempt_identity, str)
            or not attempt_identity.strip() or attempt_identity.strip() != attempt_identity):
        raise ValueError('Actual work resource and explicit attempt identity are required')
    canonical = json.dumps(packet, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')
    path = Path(package_path)
    if not path.is_absolute() or path.is_symlink() or not path.is_file():
        raise ValueError('Retained package file must match canonical package bytes')
    with path.open('rb') as stream:
        if stream.read(len(canonical) + 1) != canonical:
            raise ValueError('Retained package file must match canonical package bytes')
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    session = alias(issued, 'runId', 'run_id')
    if not isinstance(session, str) or not session.strip():
        raise ValueError('Issued review session identity is required')
    arguments = dict(sessionId=session, workResource=work_resource,
                     attemptIdentity=attempt_identity, packageResource=path.as_uri())
    if bounded_task:
        arguments['boundedTask'] = True
    state = dict(schema='sm-workflow.api-review-attempt.v1', status='PREPARED', request=copy.deepcopy(request),
                suppliedReview=copy.deepcopy(supplied_review), operation='GoalPhaseService.runGoalPhaseApiReview',
                arguments=dict(input=arguments))
    return route_selection(state, 'openai-unspecified', 'selected', 'bounded-review-selected') if bounded_task else state


def api_started(state, arguments, invocation_identity):
    if (state.get('status') != 'PREPARED' or arguments != state.get('arguments') or
            not isinstance(invocation_identity, str) or not invocation_identity.strip()):
        raise ValueError('The actual API start and prepared arguments are required')
    state = copy.deepcopy(state)
    state.update(status='STARTED', invocationIdentity=invocation_identity)
    return state


def api_complete(state, invocation_identity, response):
    if (state.get('status') not in ('STARTED', 'UNCERTAIN') or state.get('invocationIdentity') != invocation_identity
            or not isinstance(response, dict)):
        raise ValueError('Only the actual API invocation may return')
    _check_api_response(state, response)
    if response['status'] == 'COMPLETED':
        project_result(state['request'], response.get('result'))
    state = copy.deepcopy(state)
    state.update(status=response['status'] if response['status'] in ('UNCERTAIN', 'BLOCKED') else 'RETURNED',
                 response=copy.deepcopy(response))
    if response['status'] in ('UNAVAILABLE', 'DECLINED', 'BLOCKED'):
        reason = {'UNAVAILABLE': 'unavailable', 'DECLINED': 'declined', 'BLOCKED': 'budget-refused'}[response['status']]
        route_selection(state, 'openai-unspecified', 'excluded', reason)
    metadata = response.get('metadata') or {}
    if isinstance(metadata, dict) and response['status'] not in ('UNAVAILABLE', 'DECLINED', 'BLOCKED'):
        basis = metadata.get('ai.usage.reservation_basis')
        group = metadata.get('ai.usage.model_group')
        provider = metadata.get('ai.execution.provider', response.get('provider'))
        if provider == 'openai' and basis == 'verified-daily-reservation' and group in ('openai-daily-group-1', 'openai-daily-group-2'):
            route_selection(state, 'openai-daily', 'selected', 'verified-daily-reservation')
        elif provider == 'openai' and basis == 'verified-promotional-credit-reservation':
            route_selection(state, 'openai-promotional-credit', 'selected', 'verified-promotional-reservation')
    return state


def _check_api_response(state, response):
    attempt = state['arguments']['input']['attemptIdentity']
    packet = state['suppliedReview']['packet']
    if (alias(response, 'attemptIdentity', 'attempt_identity') != attempt or
            alias(response, 'continuationId', 'continuation_id') != packet['continuationId'] or
            response.get('status') not in ('COMPLETED', 'DECLINED', 'UNAVAILABLE', 'FAILED', 'BLOCKED', 'UNCERTAIN')):
        raise ValueError('API response crosses the issued attempt or continuation')
    if response['status'] == 'BLOCKED' and response.get('message') not in ('ai.input-budget', 'ai.cost-budget'):
        raise ValueError('BLOCKED requires an attributable policy reason')


def api_agent_handoff(request, state):
    """Use the ordinary agent route after a known terminal outcome without a review."""
    original = request
    request = selected_request(request)
    if (not isinstance(state, dict) or state.get('schema') != 'sm-workflow.api-review-attempt.v1'
            or state.get('operation') != 'GoalPhaseService.runGoalPhaseApiReview' or state.get('request') != request):
        raise ValueError('API handoff requires the original issued review')
    arguments = state.get('arguments', {}).get('input', {})
    response = state.get('response')
    invocation = state.get('invocationIdentity')
    if (arguments.get('boundedTask') is not True or not isinstance(invocation, str) or not invocation.strip()
            or not isinstance(response, dict) or (state.get('status'), response.get('status')) not in
            {('RETURNED', 'DECLINED'), ('RETURNED', 'UNAVAILABLE'), ('RETURNED', 'FAILED'), ('BLOCKED', 'BLOCKED')}):
        raise ValueError('API handoff requires a retained bounded API failure, decline, or unavailability')
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    package = state.get('suppliedReview', {})
    packet = package.get('packet', {})
    if (review_package(original, packet.get('files'), True, packet.get('completenessSource'), package.get('limit')) != package
            or arguments.get('sessionId') != alias(issued, 'runId', 'run_id')
            or arguments.get('workResource') != packet.get('workResource')):
        raise ValueError('API handoff crosses the selected review package')
    _check_api_response(state, response)
    return dict(status=response['status'], attemptIdentity=arguments['attemptIdentity'],
                invocationIdentity=invocation, workResource=arguments['workResource'])


def api_uncertain(state, invocation_identity, reason):
    if (state.get('status') != 'STARTED' or state.get('invocationIdentity') != invocation_identity
            or not isinstance(reason, str) or not reason.strip()):
        raise ValueError('Uncertainty requires the actual started invocation')
    state = copy.deepcopy(state)
    state.update(status='UNCERTAIN', uncertainty=reason)
    return state


def api_execution_evidence(state, references):
    """Project only actual completed invocation and caller-retained references."""
    if (state.get('status') != 'RETURNED' or state.get('response', {}).get('status') != 'COMPLETED'
            or not references or any(not isinstance(ref, dict) or set(ref) != {'identity', 'revision'} or
                                     not all(isinstance(v, str) and v for v in ref.values()) for ref in references)):
        raise ValueError('Completed API review and actual retained references are required')
    request = state['request']
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    disposition = alias(issued, 'executionRequirement', 'execution_requirement')['disposition']
    origin = alias(disposition, 'originContextIdentity', 'origin_context_identity')
    invocation = state.get('invocationIdentity')
    capture = alias(request['work'], 'operatingProfile', 'operating_profile')
    profile = capture.get('dispatch', {}).get('role') if isinstance(capture, dict) else None
    if not all(isinstance(v, str) and v for v in (origin, invocation, profile)) or invocation == origin:
        raise ValueError('Actual distinct invocation, origin and captured profile are required')
    project_result(request, state['response'].get('result'))
    evidence = dict(references=copy.deepcopy(references), workerIdentity=invocation,
                    execution=dict(placement=disposition['placement'], originContextIdentity=origin,
                                   executorContextIdentity=invocation, profileIdentity=profile))
    model = state['response'].get('model')
    if isinstance(model, str) and model:
        evidence['modelIdentity'] = model
    return evidence


def inline_complete(state, origin_context, semantic_result, observed=None, resources=None):
    issued = state['request'].get('issued_work_context', state['request'].get('issuedWorkContext'))
    requirement = alias(issued, 'executionRequirement', 'execution_requirement')
    origin = alias(requirement['disposition'], 'originContextIdentity', 'origin_context_identity')
    if state['status'] != 'INLINE' or origin_context != origin:
        raise ValueError('INLINE return requires the actual issued parent context and semantic payload')
    semantic_result = returned_result(state['request'], semantic_result)
    state = copy.deepcopy(state)
    state.update(status='RETURNED', semanticResult=copy.deepcopy(semantic_result), observed=observed,
                 resources=resources, inlineContext=origin_context)
    return state


def execution_evidence(state, references):
    """Ordinary host evidence fields; references must name actual retained artifacts.

    This conversion grants no Submit acceptance or independent evidence authority.
    Model identity is omitted unless separately observed by the provider.
    """
    if state['status'] != 'RETURNED' or state.get('selectionMismatch') or not references or any(
            set(ref) != {'identity', 'revision'} or not all(isinstance(v, str) and v for v in ref.values())
            for ref in references):
        raise ValueError('Actual returned work and retained artifact references are required')
    if _unresolved_delivery_acceptance(state) and not _delivery_clarification_valid(state, state.get('deliveryClarification')):
        raise ValueError('DeliveryAcceptance has unresolved questions; retain the return and obtain the original executor clarifying result')
    issued = state['request'].get('issued_work_context', state['request'].get('issuedWorkContext'))
    requirement = alias(issued, 'executionRequirement', 'execution_requirement')
    disposition = requirement['disposition']
    worker = state.get('inlineContext') or launch_identity(state['launchReturn'])
    origin = alias(disposition, 'originContextIdentity', 'origin_context_identity')
    if not origin:
        raise ValueError('Issued origin context is required')
    evidence = dict(references=copy.deepcopy(references), workerIdentity=worker,
        execution=dict(placement=disposition['placement'], originContextIdentity=origin,
                       executorContextIdentity=worker, profileIdentity=state['policy']['role'] if state.get('inlineContext')
                       else state['resolved']['candidate']))
    if state.get('observed') and state['observed'].get('model'):
        evidence['modelIdentity'] = state['observed']['model']
    return evidence


def launch_field_matches(launch, key, expected):
    if expected is None:
        return key not in launch
    return isinstance(expected, str) and bool(expected.strip()) and expected != 'unknown' and launch.get(key) == expected


def restore(state, request):
    original = request
    request = selected_request(request)
    if (state.get('schema') != SCHEMA
            or (state.get('request') != request and not _matches_historic_opportunity_request(state, request))):
        raise ValueError('Retained resolution belongs to a different issued Request')
    if state.get('suppliedReview'):
        supplied = state['suppliedReview']
        if not isinstance(supplied, dict) or not isinstance(supplied.get('packet'), dict):
            raise ValueError('Malformed retained supplied review package')
        packet = supplied.get('packet', {})
        if review_package(original, packet.get('files'), True, packet.get('completenessSource'), supplied.get('limit')) != supplied:
            raise ValueError('Retained supplied review package differs from its issued work')
    capture = alias(request['work'], 'operatingProfile', 'operating_profile')
    if not capture or state.get('policy') != capture.get('dispatch') or state['mapping']['revision'] != state['policy']['revision']:
        raise ValueError('Retained state contradicts its issued policy or mapping revision')
    if (state.get('runtimeDecision') != alias(capture, 'dispatchDecision', 'dispatch_decision') or
            state.get('runtimeScope') != alias(capture, 'workScope', 'work_scope')):
        raise ValueError('Retained dispatch selection or scope differs from issued runtime capture')
    if state.get('runtimeDecision') is not None:
        pinned = state.get('pinnedWork')
        if (not isinstance(pinned, dict) or pinned_scope_references(original, state['runtimeScope'],
                state['repository']) != pinned):
            raise ValueError('Retained pinned work differs from its issued runtime capture')
    specification = issued_task_specification(request)
    application = issued_strategy_application(request)
    if state.get('taskSpecification') != specification:
        raise ValueError('Retained task specification differs from issued work')
    candidates = task_candidates(state)
    prefix = state.get('attempts', [])
    if [a['candidate'] for a in prefix] != candidates[:len(prefix)] or any(
            a.get('status') != 'UNAVAILABLE' or a.get('executionStarted') is not False or
            a.get('concrete') != concrete_assignment(state['mapping'], state.get('runtimeDecision'), a['candidate']) for a in prefix):
        raise ValueError('Retained fallback observations contradict the finite candidate prefix')
    _launch_retry_start(state, None)
    retained_launch = _retained_launch_handoff(state) if state.get('launchHandoff') is not None else state.get('launch')
    if retained_launch is not None:
        resolved = state['resolved']
        if len(prefix) >= len(candidates) or resolved['candidate'] != candidates[len(prefix)] or \
                resolved['concrete'] != concrete_assignment(state['mapping'], state.get('runtimeDecision'), resolved['candidate']) or \
                not launch_field_matches(retained_launch, 'model', resolved['concrete']['model']) or \
                not launch_field_matches(retained_launch, 'reasoning_effort', resolved['concrete']['effort']):
            raise ValueError('Retained launch contradicts its concrete resolution')
    if specification is not None and retained_launch is not None:
        encoded = json.dumps(specification, ensure_ascii=False, sort_keys=True, separators=(',', ':'))
        if encoded not in retained_launch.get('message', ''):
            raise ValueError('Retained launch lacks its exact issued task specification')
    if application is not None and retained_launch is not None:
        encoded = json.dumps(application, ensure_ascii=False, sort_keys=True, separators=(',', ':'))
        if encoded not in retained_launch.get('message', ''):
            raise ValueError('Retained launch lacks its exact adopted strategy application')
    if state.get('launchReturn') is not None:
        identity = launch_identity(state['launchReturn'])
        if (state.get('executorIdentity', identity) != identity or
                (state.get('launchHandoff') is not None and identity.rsplit('/', 1)[-1] != state['launch']['task_name'])):
            raise ValueError('Retained executor contradicts the actual tool return')
    if 'actualLaunch' in state and (state.get('launchReturn') is None or
            not _delivery_launch_arguments(state, state['actualLaunch']) or
            launch_identity(state['launchReturn']).rsplit('/', 1)[-1] != state['actualLaunch']['task_name']):
        raise ValueError('Recovered DeliveryAcceptance launch contradicts the prepared work')
    if 'deliveryClarification' in state and (state['status'] != 'RETURNED' or not _unresolved_delivery_acceptance(state) or
            not _delivery_clarification_valid(state, state['deliveryClarification'])):
        raise ValueError('Retained clarification differs from its unresolved delivery judgment')
    return copy.deepcopy(state)  # no configuration or capability re-resolution


def dispatch(request, mapping, capabilities, launch, root=None, repository=None, request_artifact=None):
    """Use an ordinary caller-supplied tool, preserving exact arguments/return."""
    state = prepare(request, mapping, capabilities, root, repository, request_artifact)
    if state['status'] == 'PREPARED':
        if state.get('requestArtifact') and not state.get('suppliedReview'):
            state = claim_launch(state, request)
        arguments = copy.deepcopy(state['launch'])
        result = launch(**arguments)
        state = launched(state, arguments, result)
    return state


CODEX_OPPORTUNITY_SCHEMA = 'sm-workflow.codex-opportunity-event.v1'
CODEX_OPPORTUNITY_WORKFLOWS = {
    'GoalPhaseWorkResult': 'goal-phase',
    'DelegateTaskWorkResult': 'delegate-task',
    'StandaloneFixWorkResult': 'standalone-fix',
    'GoalTaskWorkResult': 'goal-task',
}
CODEX_OPPORTUNITY_IDENTITY = re.compile(r'[A-Za-z0-9:_.+@#/%-]{1,512}')
CODEX_OPPORTUNITY_SECRET = re.compile(r'(?:^|[:.@#/%+])sk-[A-Za-z0-9_-]{16,}', re.IGNORECASE)
CODEX_OPPORTUNITY_OUTCOMES = ('accept', 'completed', 'repair', 'partial', 'decision-needed')


def _codex_opportunity_identity(value):
    return (isinstance(value, str) and CODEX_OPPORTUNITY_IDENTITY.fullmatch(value)
            and not CODEX_OPPORTUNITY_SECRET.search(value))


def _codex_opportunity_field(work):
    keys = ('aiOpportunity', 'ai_opportunity')
    locations = [(None, key) for key in keys if key in work]
    for name in ('operatingProfile', 'operating_profile'):
        profile = work.get(name)
        if isinstance(profile, dict):
            locations.extend((name, key) for key in keys if key in profile)
    return locations[0] if len(locations) == 1 else None


def _codex_opportunity_scope(state):
    if state.get('schema') != SCHEMA:
        return None
    request = state.get('request')
    if not isinstance(request, dict) or request.get('kind') != 'Request':
        return None
    work = request.get('work')
    if not isinstance(work, dict):
        return None
    location = _codex_opportunity_field(work)
    if location is None:
        return None
    profile, key = location
    scope = (work if profile is None else work[profile])[key]
    if not isinstance(scope, dict) or len(scope) != 8:
        return None
    result_type = alias(request, 'resultType', 'result_type')
    workflow = CODEX_OPPORTUNITY_WORKFLOWS.get(result_type) if isinstance(result_type, str) else None
    issued = alias(request, 'issuedWorkContext', 'issued_work_context')
    if (workflow is None or scope.get('workflow') != workflow or (profile is not None) != (workflow == 'goal-phase')
            or not isinstance(issued, dict)):
        return None
    issued_type = alias(issued, 'resultType', 'result_type')
    if ('resultType' in issued or 'result_type' in issued) and issued_type != result_type:
        return None
    session, continuation = scope.get('session'), scope.get('continuation')
    work_kind = alias(scope, 'workKind', 'work_kind')
    opportunity = alias(scope, 'opportunityId', 'opportunity_id')
    step, candidate = scope.get('step'), scope.get('candidate')
    if (session != alias(issued, 'runId', 'run_id')
            or continuation != alias(issued, 'continuationId', 'continuation_id')
            or work_kind != work.get('kind')
            or not all(_codex_opportunity_identity(item) for item in (session, continuation, work_kind, opportunity, step))
            or (candidate != '' and not _codex_opportunity_identity(candidate))):
        return None
    checkout = scope.get('checkout')
    if (not isinstance(checkout, str) or checkout != state.get('repository') or not checkout.isprintable()
            or len(checkout.encode('utf-8')) > 1024 or not Path(checkout).is_absolute()
            or str(Path(checkout).resolve(strict=True)) != checkout):
        return None
    return dict(checkout=checkout, workflow=workflow, session=session, step=step, candidate=candidate, request=opportunity,
                opportunityId=opportunity, workKind=work_kind, continuation=continuation)


def _matches_historic_opportunity_request(state, request):
    # A public reread may expose a projection after the original Request was retained.
    # Keep the original state and launch inputs as the execution record.
    try:
        if _codex_opportunity_scope(dict(state, request=request)) is None:
            return False
    except (OSError, RuntimeError, ValueError):
        return False
    work = request['work'].copy()
    profile, key = _codex_opportunity_field(work)
    owner = work
    if profile is not None:
        owner = work[profile].copy()
        work[profile] = owner
    del owner[key]
    return state.get('request') == dict(request, work=work)


def _codex_opportunity_facts(operation, previous, state):
    attempts = previous.get('attempts')
    if not isinstance(attempts, list) or len(attempts) >= 16:
        return
    if any(not isinstance(attempt, dict) or attempt.get('status') != 'UNAVAILABLE'
           or attempt.get('executionStarted') is not False for attempt in attempts):
        return
    index = len(attempts)
    if operation in ('launched', 'recover_delivery_launch', 'rejected') and all(attempt.get('source') for attempt in attempts):
        for skipped in range(index):
            yield skipped, 'skip', 'model-effort-unavailable', 'not-dispatched'
    if operation in ('launched', 'recover_delivery_launch'):
        yield index, 'launched', 'caller-launch-observed', None
    elif operation == 'complete':
        if _unresolved_delivery_acceptance(state):
            yield index, 'result', 'returned', 'returned'
            return
        outcome = state['semanticResult'].get('outcome')
        outcome = outcome if outcome in CODEX_OPPORTUNITY_OUTCOMES else 'returned'
        yield index, 'result', outcome, outcome
    elif operation == 'uncertain':
        yield index, 'outcome-unknown', 'caller-result-unconfirmed', 'uncertain'
    elif state['status'] == 'STOPPED':
        yield index, 'outcome-unknown', 'caller-launch-unconfirmed', 'uncertain'
    else:
        # Only the confirmed unstarted model/effort rejection can reach resolve again.
        yield index, 'not-dispatched', 'model-effort-unavailable', 'not-dispatched'
        for skipped in range(index + 1, len(state['attempts'])):
            yield skipped, 'skip', 'model-effort-unavailable', 'not-dispatched'


def _append_codex_opportunity_events(scope, facts, retry_start=None):
    def attempt_identity(index):
        attempt = f"{scope['continuation']}:codex:{index + 1}"
        retry_number = _launch_retry_number(index, retry_start)
        return attempt if retry_number is None else f'{attempt}:retry:{retry_number}'

    directory_flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    with ExitStack() as close:
        root, *parts = Path(scope['checkout']).parts
        directory = os.open(root, directory_flags)
        close.callback(os.close, directory)
        for name in parts:
            directory = os.open(name, directory_flags, dir_fd=directory)
            close.callback(os.close, directory)
        for name in ('target', 'sm-workflow', 'logs'):
            try:
                os.mkdir(name, dir_fd=directory)
            except FileExistsError:
                pass
            directory = os.open(name, directory_flags, dir_fd=directory)
            close.callback(os.close, directory)
        flags = os.O_RDWR | os.O_APPEND | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK
        log = os.open('codex-ai-opportunities.jsonl', flags, 0o600, dir_fd=directory)
        close.callback(os.close, log)
        info = os.fstat(log)
        if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
            raise OSError('Codex opportunity log must be a regular file owned by the checkout')
        pending = {(attempt_identity(index), event)
                   for index, event, _, _ in facts}
        with os.fdopen(os.dup(log), 'rb') as retained:
            for line in retained:
                try:
                    row = json.loads(line)
                except (UnicodeDecodeError, ValueError):
                    continue
                if (isinstance(row, dict) and row.get('schemaVersion') == CODEX_OPPORTUNITY_SCHEMA
                        and all(row.get(key) == scope[key] for key in ('session', 'opportunityId', 'continuation'))
                        and isinstance(row.get('attempt'), str) and isinstance(row.get('event'), str)):
                    pending.discard((row['attempt'], row['event']))
        for index, event, reason, disposition in facts:
            attempt = attempt_identity(index)
            if (attempt, event) not in pending:
                continue
            row = dict(scope, schemaVersion=CODEX_OPPORTUNITY_SCHEMA,
                       timestamp=datetime.now(timezone.utc).isoformat().replace('+00:00', 'Z'),
                       attempt=attempt, tool='codex',
                       event=event, reason=reason, disposition=disposition)
            line = (json.dumps(row, ensure_ascii=False, separators=(',', ':')) + '\n').encode('utf-8')
            if os.write(log, line) != len(line):
                raise OSError('Short Codex opportunity log write')
            pending.remove((attempt, event))


def _record_codex_opportunity_transition(operation, previous, state):
    try:
        scope = _codex_opportunity_scope(previous)
        if scope is not None and previous.get('routeSelection') == dict(
                schema='sm-workflow.caller-route-selection.v1', session=scope['session'], continuation=scope['continuation'],
                kind=scope['workKind'], route='codex', disposition='selected', reason='candidate-available'):
            facts = tuple(_codex_opportunity_facts(operation, previous, state))
            if facts:
                handoff = previous.get('launchHandoff') or {}
                retry_start = _launch_retry_start(previous, handoff.get('interruption'))
                _append_codex_opportunity_events(scope, facts, retry_start)
    except (OSError, RuntimeError):
        print('sm-workflow could not write a Codex opportunity event', file=sys.stderr)
    except ValueError:
        # Contradictory optional aliases do not invalidate the dispatch transition.
        pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('operation', choices=['prepare', 'review_package', 'assemble_review_package', 'claim_launch', 'retry_interrupted_launch', 'retry_launch_name_collision', 'launched', 'recover_delivery_launch', 'rejected', 'complete', 'clarify_delivery_result', 'uncertain', 'api_prepare', 'api_started', 'api_complete', 'api_uncertain', 'api_execution_evidence', 'inline_complete', 'execution_evidence', 'caller_route_observation', 'submission_with_caller_route', 'restore', 'phase_design_prepare', 'phase_design_handoff', 'phase_design_launched', 'phase_design_capture', 'subscription_prepare', 'subscription_design_launched', 'subscription_design_receipt', 'attach_subscription_capabilities'])
    parser.add_argument('input', help='JSON object containing operation arguments; output is stdout only')
    args = parser.parse_args()
    values = json.loads(Path(args.input).read_text())
    state = globals()[args.operation](**values)
    print(json.dumps(state, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
