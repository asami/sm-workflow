# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""Deterministic adapter contracts; tool returns below are specification-owned."""
import copy
import concurrent.futures
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import tomllib
import unittest
from unittest import mock

# Loading the real generated installer must leave its packaged resource tree intact.
sys.dont_write_bytecode = True

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('dispatch_adapter', ROOT / 'scripts/goal-phase-dispatch.py')
A = importlib.util.module_from_spec(spec)
spec.loader.exec_module(A)


class DispatchSpec(unittest.TestCase):
    def test_phase_launch_matches_only_the_same_issued_design_and_prompt_prefix(self):
        claimed = '{"phase":"authorized","paths":["Minutes.scala"]}'
        launch = {'model': 'gpt-6-astra', 'reasoning_effort': 'xhigh', 'message': 'Design:\n' + claimed}
        prepared = {'schema': 'sm-workflow.phase-design-dispatch.v1', 'status': 'PREPARED',
                    'claim': {'designInput': claimed}, 'launch': launch}
        actual = dict(launch, message='Design:\n{"phase": "authorized", "paths": ["Minutes.scala" ]}')
        started = A.phase_design_launched(prepared, actual, {'task_name': 'actual-designer'})
        self.assertEqual(started['actualLaunch'], actual)
        for changed in (dict(actual, model='different'),
                        dict(actual, message=actual['message'].replace('Design:', 'Rewrite:')),
                        dict(actual, message=actual['message'].replace('Minutes.scala', 'Other.scala')),
                        dict(actual, message='Design:\n{"phase":"other","phase":"authorized","paths":["Minutes.scala"]}')):
            with self.assertRaises(ValueError):
                A.phase_design_launched(prepared, changed, {'task_name': 'actual-designer'})

    def _phase_design_claim(self):
        design = {'schema': 'sm-workflow.phase-design-input.v1', 'binding': {'session': 'design-session'},
                  'model': 'gpt-6.3-astra', 'reasoningEffort': 'xhigh',
                  'purpose': 'Review the admitted source only.\n' + '設計を確認する。🧪' * 5000}
        ack = {'schemaVersion': 'sm-workflow.phase-design-claim-ack.v1', 'status': 'claimed',
               'sessionId': 'design-session', 'strategyReference': 'phase-strategy:64',
               'attemptIdentity': 'design-attempt', 'sourceRevision': '64', 'pendingRevision': '66',
               'claimRevision': '67', 'callerIdentity': 'caller', 'participantIdentity': 'designer',
               'designInput': json.dumps(design, ensure_ascii=False)}
        current = {key: ack[key] for key in ('sessionId', 'strategyReference', 'attemptIdentity',
                                             'sourceRevision', 'callerIdentity')}
        current.update(schema='sm-workflow.phase-design-state.v1', disposition='caller-claimed',
                       pendingRevision=ack['claimRevision'])
        launch = {'task_name': 'fixture-designer', 'model': design['model'], 'reasoning_effort': design['reasoningEffort'],
                  'message': '設計\nRead only the paths in the original instructions.\n' + ack['designInput']}
        return ack, current, launch

    def _phase_design_handoff_path(self, directory, prepared):
        return Path(directory) / f"phase-design-handoff-{prepared['claimDigest']}.txt"

    def test_phase_design_prepares_and_captures_a_short_exact_reference(self):
        # Given an actual fixture claim and full Unicode instructions.
        ack, current, launch = self._phase_design_claim()
        with tempfile.TemporaryDirectory() as directory:
            directory = str(Path(directory).resolve())
            # When the caller prepares the ordinary launch.
            prepared = A.phase_design_prepare(ack, current, launch, directory)
            # Then private evidence retains the full bytes and selected launch fields.
            handoff = self._phase_design_handoff_path(directory, prepared)
            actual = prepared['launch']
            original = launch['message'].encode('utf-8')
            self.assertGreater(len(original), 100_000)
            self.assertEqual(handoff.read_bytes(), original)
            self.assertEqual(stat.S_IMODE(handoff.stat().st_mode), 0o600)
            self.assertEqual(actual, dict(launch, message=actual['message']))
            self.assertLess(len(actual['message'].encode('utf-8')), 1024)
            self.assertIn(handoff.name, actual['message'])
            marker = Path(directory, prepared['claimRecord'])
            self.assertEqual(json.loads(marker.read_bytes())['state']['launch'], launch)
            with self.assertRaises(ValueError):
                A.phase_design_prepare(ack, current, launch, directory)

            # When the caller reports the actual launch and terminal return.
            started = A.phase_design_launched(prepared['state'], actual, {'agent_id': 'designer'})
            terminal = {'executorIdentity': 'designer', 'status': 'completed', 'resultBytes': '{"design":"設計"}'}
            observed = {'executorIdentity': 'designer', 'model': actual['model'], 'effort': actual['reasoning_effort']}
            pointer = A.phase_design_capture(started, terminal, observed, directory)
            # Then the observed arguments retain the short reference verbatim.
            self.assertEqual(pointer['schema'], 'sm-workflow.phase-design-caller-resource.v1')
            captured = next(Path(directory).glob('phase-design-result-*.json'))
            data = captured.read_bytes()
            self.assertEqual(pointer['sha256'], hashlib.sha256(data).hexdigest())
            raw = json.loads(data)['state']['observation']['rawObservation']
            self.assertEqual(raw['actualLaunch'], actual)
            self.assertEqual(raw['designBytes'], terminal['resultBytes'])
            self.assertEqual(handoff.read_bytes(), original)

    def test_phase_design_handoff_converts_a_legacy_preparation_once(self):
        # Given a canonical historical PREPARED marker produced before short handoffs.
        ack, current, launch = self._phase_design_claim()
        legacy = {'schema': 'sm-workflow.phase-design-dispatch.v1', 'status': 'PREPARED',
                  'claim': ack, 'launch': launch}
        with tempfile.TemporaryDirectory() as directory:
            directory = str(Path(directory).resolve())
            prepared = A._capture_native_claim(legacy, ack, directory, 'phase-design-claim-',
                                                'sm-workflow.phase-design-claim-consumption.v1')
            marker = Path(directory, prepared['claimRecord'])
            original_marker = marker.read_bytes()
            handoff = self._phase_design_handoff_path(directory, prepared)
            started = A.phase_design_launched(legacy, launch, {'agent_id': 'previous-designer'})

            # When a stale claim or a started envelope is supplied, no handoff is emitted.
            with self.assertRaises(ValueError):
                A.phase_design_handoff(prepared, dict(current, pendingRevision='68'), directory)
            with self.assertRaises(ValueError):
                A.phase_design_handoff(dict(prepared, state=started), current, directory)
            self.assertFalse(handoff.exists())

            # Then the existing claim can provide a single short launch and keeps its marker.
            converted = A.phase_design_handoff(prepared, current, directory)
            self.assertEqual(converted['claimRecord'], prepared['claimRecord'])
            self.assertEqual(converted['claimDigest'], prepared['claimDigest'])
            self.assertEqual(marker.read_bytes(), original_marker)
            self.assertEqual(handoff.read_bytes(), launch['message'].encode('utf-8'))
            self.assertIn(handoff.name, converted['launch']['message'])
            self.assertLess(len(converted['launch']['message'].encode('utf-8')), 1024)
            for prior in (prepared, converted):
                with self.assertRaises(ValueError):
                    A.phase_design_handoff(prior, current, directory)
            actual = converted['launch']
            started = A.phase_design_launched(converted['state'], actual, {'agent_id': 'designer'})
            self.assertEqual(started['actualLaunch'], actual)

    def test_phase_design_launch_rejects_changed_reference_arguments_and_evidence(self):
        # Given a prepared short launch and its original private handoff.
        ack, current, launch = self._phase_design_claim()
        with tempfile.TemporaryDirectory() as directory:
            directory = str(Path(directory).resolve())
            prepared = A.phase_design_prepare(ack, current, launch, directory)
            state, actual = prepared['state'], prepared['launch']
            with self.assertRaises(ValueError):
                A.phase_design_launched(state, dict(actual, message=actual['message'] + '\n'), {'agent_id': 'designer'})
            with self.assertRaises(ValueError):
                A.phase_design_launched(state, actual, {})

            # When the file bytes change, the exact short arguments cannot record a launch.
            handoff = self._phase_design_handoff_path(directory, prepared)
            with handoff.open('ab') as stream:
                stream.write(b'\n')
            with self.assertRaises(ValueError):
                A.phase_design_launched(state, actual, {'agent_id': 'designer'})
            self.assertEqual(state['status'], 'PREPARED')
            self.assertEqual(list(Path(directory).glob('phase-design-result-*.json')), [])

    def test_explicit_native_detail_selects_original_request_and_refuses_crossed_revision(self):
        # Given a retained owner response and the unchanged original issued context.
        request = {'kind': 'Request', 'submit_session_id': 'session', 'work': {'kind': 'ImplementStep'},
                   'issued_work_context': {'continuation_id': 'issued-work', 'expected_revision': '7'}}
        detail = {'availability': 'available', 'reference': {
            'schema_version': 'sm-workflow.retained-work-reference.v1', 'session_id': 'session',
            'identity': 'issued-work', 'revision': '7'}, 'response': copy.deepcopy(request)}
        original = copy.deepcopy(detail)
        # When dispatch selects the explicit public detail response.
        self.assertEqual(A.selected_request(detail), request)
        # Then no complete historical envelope is rebuilt or modified.
        self.assertEqual(detail, original)
        detail['reference']['revision'] = '8'
        with self.assertRaisesRegex(ValueError, 'crosses its issued'):
            A.selected_request(detail)

    def test_compact_control_requires_explicit_detail_without_launch_or_lookup(self):
        # Given an actual compact control context with its native reference.
        compact = {'kind': 'Request', 'issued_work_context': {'continuation_id': 'native-work'},
                   'retained_work': {'resource': 'sm-workflow-work:actual-owner'}}
        # When passive dispatch has no selected semantic body yet.
        # Then it requests the explicit owner read without inferring work or a fallback.
        with self.assertRaisesRegex(ValueError, 'explicit read-work/detail read'):
            A.prepare(compact, {}, [])

    def test_unsupported_python_fails_before_role_loading_or_launch(self):
        # Given a system interpreter below the shared caller's declared minimum.
        for version in ((3, 9, 6), (3, 11, 9)):
            unsupported = importlib.util.spec_from_file_location('unsupported_dispatch',
                                                               ROOT / 'scripts/goal-phase-dispatch.py')
            module = importlib.util.module_from_spec(unsupported)
            # When the module is loaded, no role, capability or agent is touched.
            with mock.patch.object(sys, 'version_info', version):
                # Then the environment error identifies the supported entry route.
                with self.assertRaisesRegex(RuntimeError,
                                            'ENVIRONMENT_PRECONDITION_ERROR: stable CPython >=3.12'):
                    unsupported.loader.exec_module(module)

    def setUp(self):
        self.mapping = json.loads((ROOT / 'skills/sm-goal-phase/dispatch-mappings.json').read_text())
        self.request = {'kind': 'Request', 'retained_work': {'resource': 'sm-workflow-work:actual'},
            'work': {'kind': 'ReviewStep', 'operating_profile': {
            'dispatch': {'revision': A.REVISION, 'role': 'mechanical',
                         'candidates': ['mechanical', 'small', 'sol-medium', 'difficult', 'hardest'], 'placement': 'DELEGATED',
                         'edges': copy.deepcopy(self.mapping['edges'])}}},
            'issued_work_context': {'continuation_id': 'fixture:work:1', 'expected_revision': '2',
                'execution_requirement': {'disposition': {'placement': 'DELEGATED', 'independence': 'REQUIRED', 'origin_context_identity': 'fixture-parent'},
                                          'review_required': True}}}
        self.facts = [dict(model=c['model'], effort=c['effort'], availability='available', source='fixture-capability')
                      for c in self.mapping['assignments'].values()]

    def prepare(self, facts=None):
        return A.prepare(self.request, self.mapping, self.facts if facts is None else facts, ROOT, ROOT)

    def _codex_opportunity_request(self, checkout, phase):
        request = copy.deepcopy(self.request)
        work = request['work']
        if not phase:
            work['kind'] = 'Implement'
        result_type = 'GoalPhaseWorkResult' if phase else 'DelegateTaskWorkResult'
        session = 'phase:p30' if phase else 'delegate:managed-worktree%3Aphase-25'
        continuation = session + ':work:1'
        request['result_type'] = result_type
        request['issued_work_context'].update(run_id=session, continuation_id=continuation, result_type=result_type)
        scope = dict(checkout=str(checkout.resolve()), workflow='goal-phase' if phase else 'delegate-task',
                     session=session, step='P30-03' if phase else work['kind'], candidate='a' * 40 if phase else '',
                     opportunity_id=continuation + ':opportunity', work_kind=work['kind'], continuation=continuation)
        owner = work['operating_profile'] if phase else work
        owner['ai_opportunity'] = scope
        return request, scope

    def _codex_transition_cli(self, directory, operation, **args):
        input_path = directory / 'transition-input.json'
        input_path.write_text(json.dumps(args), encoding='utf-8')
        result = subprocess.run([sys.executable, str(ROOT / 'scripts/goal-phase-dispatch.py'), operation, str(input_path)],
                                capture_output=True, text=True, timeout=10, check=True)
        return json.loads(result.stdout), result.stderr

    def test_restore_should_allow_only_the_added_opportunity_for_historic_phase_and_delegate_state(self):
        with tempfile.TemporaryDirectory() as directory:
            checkout = Path(directory)
            for phase in (True, False):
                with self.subTest(phase=phase):
                    # Given an original started Request retained before the public projection was added.
                    reread, _ = self._codex_opportunity_request(checkout, phase)
                    historic = copy.deepcopy(reread)
                    owner = historic['work']['operating_profile'] if phase else historic['work']
                    del owner['ai_opportunity']
                    prepared = A.prepare(historic, self.mapping, self.facts, ROOT, checkout)
                    retained = A.launched(prepared, prepared['launch'], {'task_name': 'actual-worker'})
                    del retained['routeSelection']
                    unchanged = copy.deepcopy(retained)

                    # When the same issued work is reread with only the new telemetry projection.
                    restored = A.restore(retained, reread)

                    # Then the original Request, tool evidence and launch inputs remain exact.
                    self.assertEqual(restored, unchanged)
                    self.assertEqual(retained, unchanged)
                    self.assertEqual(restored['request'], historic)
                    self.assertFalse((checkout / 'target').exists())

    def test_restore_should_refuse_crossed_or_changed_opportunity_and_other_request_changes(self):
        # Given the same work retained before or after exposure of its telemetry projection.
        with tempfile.TemporaryDirectory() as directory:
            checkout = Path(directory)
            projected, _ = self._codex_opportunity_request(checkout, False)
            historic = copy.deepcopy(projected)
            del historic['work']['ai_opportunity']
            legacy_state = A.prepare(historic, self.mapping, self.facts, ROOT, checkout)
            projected_state = A.prepare(projected, self.mapping, self.facts, ROOT, checkout)
            crossed = copy.deepcopy(projected)
            crossed['work']['ai_opportunity']['continuation'] = 'outside:continuation'
            ambiguous = copy.deepcopy(projected)
            ambiguous['work']['aiOpportunity'] = copy.deepcopy(ambiguous['work']['ai_opportunity'])
            altered = copy.deepcopy(projected)
            altered['work']['purpose'] = 'different issued task'
            changed_scope = copy.deepcopy(projected)
            changed_scope['work']['ai_opportunity']['opportunity_id'] = 'different:opportunity'

            for retained, reread in ((legacy_state, crossed), (legacy_state, ambiguous), (legacy_state, altered),
                                     (projected_state, historic), (projected_state, changed_scope)):
                # When the reread crosses or changes retained work or an existing projection.
                # Then it cannot be used to restore that state.
                with self.assertRaisesRegex(ValueError, 'different issued Request'):
                    A.restore(retained, reread)

    def test_cli_and_import_should_share_codex_lifecycle_logging_and_idempotence(self):
        with tempfile.TemporaryDirectory() as directory:
            directory = Path(directory)
            for workflow in ('review', 'validation-repair', 'delegation'):
                with self.subTest(workflow=workflow):
                    # Given an admitted checkout with a runtime-owned log and issued caller work.
                    phase = workflow != 'delegation'
                    checkout = directory / workflow
                    logs = checkout / 'target/sm-workflow/logs'
                    logs.mkdir(parents=True)
                    native_log = logs / 'ai-opportunities.jsonl'
                    native_log.write_bytes(b'{"native":"original"}\n')
                    request, scope = self._codex_opportunity_request(checkout, phase)
                    if workflow == 'validation-repair':
                        request['work']['kind'] = scope['work_kind'] = 'RepairStep'
                        scope['candidate'] = ''
                        scope['opportunity_id'] = scope['session'] + ':ordered-validation:666:validation'
                    request['work']['purpose'] = 'private prompt specimen'
                    prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout)
                    log = logs / 'codex-ai-opportunities.jsonl'
                    tool_result = {'task_name': 'actual-worker'}
                    # When the imported adapter sees the actual tool response and the worker return.
                    started = A.launched(prepared, prepared['launch'], tool_result)
                    outcome = 'accept' if workflow == 'review' else 'completed'
                    result = {'outcome': outcome, 'summary': 'private return specimen'}
                    returned = A.complete(started, 'actual-worker', result)
                    observed = log.read_bytes()
                    replayed_start, launch_stderr = self._codex_transition_cli(directory, 'launched', state=prepared,
                        arguments=prepared['launch'], result=tool_result)
                    replayed_return, return_stderr = self._codex_transition_cli(directory, 'complete', state=started,
                        agent_id='actual-worker', semantic_result=result)

                    # Then the CLI emits the same state and does not log a second launch or return.
                    self.assertEqual((started['status'], returned['status']), ('STARTED', 'RETURNED'))
                    self.assertEqual((replayed_start, replayed_return), (started, returned))
                    self.assertEqual(log.read_bytes(), observed)
                    self.assertEqual((launch_stderr, return_stderr), ('', ''))
                    self.assertEqual(native_log.read_bytes(), b'{"native":"original"}\n')
                    raw = log.read_text(encoding='utf-8')
                    rows = [json.loads(line) for line in raw.splitlines()]
                    self.assertEqual([row['event'] for row in rows], ['launched', 'result'])
                    for row in rows:
                        self.assertEqual(row['schemaVersion'], 'sm-workflow.codex-opportunity-event.v1')
                        for field in ('checkout', 'workflow', 'session', 'step', 'candidate', 'continuation'):
                            self.assertEqual(row[field], scope[field])
                        self.assertEqual(row['workKind'], scope['work_kind'])
                        self.assertEqual(row['request'], scope['opportunity_id'])
                        self.assertEqual(row['opportunityId'], scope['opportunity_id'])
                        self.assertEqual(row['attempt'], scope['continuation'] + ':codex:1')
                        self.assertEqual(row['tool'], 'codex')
                        self.assertTrue(row['timestamp'].endswith('Z'))
                    self.assertEqual(rows[-1]['disposition'], outcome)
                    self.assertNotIn('private ', raw)

    def test_caller_observation_requires_the_matching_returned_worker_for_launch_arguments(self):
        with tempfile.TemporaryDirectory() as directory:
            checkout = Path(directory).resolve()
            request, scope = self._codex_opportunity_request(checkout, True)
            request['session_id'] = scope['session']
            prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout)
            started = A.launched(prepared, prepared['launch'], {'task_name': '/root/fixture-worker'})
            returned = A.complete(started, '/root/fixture-worker', {'outcome': 'accept', 'summary': 'Fixture review'})

            self.assertNotIn('codexLaunch', A.caller_route_observation(prepared)['state'])
            self.assertNotIn('codexLaunch', A.caller_route_observation(started)['state'])
            observation = A.caller_route_observation(returned)['state']['codexLaunch']
            self.assertEqual(observation, {
                'model': started['launch']['model'],
                'reasoning_effort': started['launch']['reasoning_effort'],
                'executor': '/root/fixture-worker',
            })
            self.assertNotIn('codexLaunch', A.caller_route_observation(dict(returned,
                launchReturn={'task_name': '/root/other-worker'}))['state'])
            self.assertNotIn('codexLaunch', A.caller_route_observation(dict(returned, launchReturn={}))['state'])
            for identity in ('worker\ninvalid', 'x' * 513):
                self.assertNotIn('codexLaunch', A.caller_route_observation(dict(returned,
                    launchReturn={'task_name': identity}, executorIdentity=identity))['state'])

    def test_cli_should_leave_no_codex_log_for_historical_or_crossed_scope(self):
        with tempfile.TemporaryDirectory() as directory:
            directory = Path(directory)
            checkout = directory / 'checkout'
            outside = directory / 'outside'
            checkout.mkdir()
            outside.mkdir()
            invalid = {'checkout': str(outside), 'workflow': 'goal-task', 'session': 'other:session',
                       'continuation': 'other:work', 'work_kind': 'Review', 'candidate': 'invalid\nvalue',
                       'opportunity_id': 'sk-proj-example-that-must-not-be-logged'}
            for field, value in [('missing', None), ('ambiguous', None), ('result_type', 'GoalTaskWorkResult'),
                                 *invalid.items()]:
                with self.subTest(field=field):
                    # Given otherwise valid work carrying no attributable Codex log scope.
                    request, scope = self._codex_opportunity_request(checkout, False)
                    if field == 'missing':
                        del request['work']['ai_opportunity']
                    elif field == 'ambiguous':
                        request['work']['operating_profile']['aiOpportunity'] = scope
                    elif field == 'result_type':
                        request['issued_work_context']['result_type'] = value
                    else:
                        scope[field] = value
                    prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout)

                    # When the CLI records the successful tool response.
                    started, stderr = self._codex_transition_cli(directory, 'launched', state=prepared,
                        arguments=prepared['launch'], result={'task_name': 'actual-worker'})

                    # Then the transition succeeds and neither location acquires a log.
                    self.assertEqual((started['status'], stderr), ('STARTED', ''))
                    self.assertFalse((checkout / 'target').exists())
                    self.assertFalse((outside / 'target').exists())

    def test_cli_should_record_confirmed_fallback_and_keep_ambiguous_failures_unknown(self):
        with tempfile.TemporaryDirectory() as directory:
            directory = Path(directory)
            checkout = directory / 'checkout'
            checkout.mkdir()
            # Given one unavailable model/effort followed by an eligible launch.
            request, scope = self._codex_opportunity_request(checkout, False)
            facts = copy.deepcopy(self.facts)
            facts[0]['availability'] = 'unavailable'
            prepared = A.prepare(request, self.mapping, facts, ROOT, checkout)
            logs = checkout / 'target/sm-workflow/logs'

            # When a confirmed rejection permits fallback and its subsequent actual launch loses the response.
            fallback, _ = self._codex_transition_cli(directory, 'rejected', state=prepared, arguments=prepared['launch'],
                rejection={'kind': 'model-effort-unavailable', 'executionStarted': False, 'source': 'tool'}, capabilities=facts)
            started, _ = self._codex_transition_cli(directory, 'launched', state=fallback, arguments=fallback['launch'],
                result={'task_name': 'actual-worker'})
            lost, _ = self._codex_transition_cli(directory, 'uncertain', state=started, agent_id='actual-worker',
                reason='private uncertainty specimen')
            stopped, _ = self._codex_transition_cli(directory, 'rejected', state=prepared, arguments=prepared['launch'],
                rejection={'kind': 'transport', 'executionStarted': False, 'source': 'private rejection specimen'},
                capabilities=facts)

            # Then only confirmed nonexecution is recorded as non-dispatch and both ambiguities stay unknown.
            self.assertEqual((fallback['status'], lost['status'], stopped['status']), ('PREPARED', 'UNCERTAIN', 'STOPPED'))
            raw = (logs / 'codex-ai-opportunities.jsonl').read_text(encoding='utf-8')
            rows = [json.loads(line) for line in raw.splitlines()]
            self.assertEqual([row['event'] for row in rows],
                             ['skip', 'not-dispatched', 'launched', 'outcome-unknown', 'outcome-unknown'])
            self.assertEqual([row['attempt'] for row in rows],
                             [scope['continuation'] + f':codex:{index}' for index in (1, 2, 3, 3, 2)])
            self.assertEqual(rows[-1]['disposition'], 'uncertain')
            self.assertNotIn('private ', raw)
            self.assertFalse((logs / 'ai-opportunities.jsonl').exists())

    def test_cli_should_report_codex_log_symlink_failure_without_masking_dispatch(self):
        with tempfile.TemporaryDirectory() as directory:
            directory = Path(directory)
            checkout = directory / 'checkout'
            outside = directory / 'outside'
            checkout.mkdir()
            outside.mkdir()
            # Given matching work whose checkout log directory would escape through a symlink.
            (checkout / 'target').symlink_to(outside, target_is_directory=True)
            request, _ = self._codex_opportunity_request(checkout, True)
            prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout)

            # When the CLI records the actual launch.
            started, stderr = self._codex_transition_cli(directory, 'launched', state=prepared,
                arguments=prepared['launch'], result={'task_name': 'actual-worker'})

            # Then dispatch succeeds, reports the append failure and leaves the other directory empty.
            self.assertEqual(started['status'], 'STARTED')
            self.assertEqual(stderr, 'sm-workflow could not write a Codex opportunity event\n')
            self.assertEqual(list(outside.iterdir()), [])

    def test_retained_runtime_decision_controls_route_and_prevents_fallback(self):
        self.request['work']['kind'] = 'ImplementStep'
        self.request['work']['purpose'] = 'Implement the issued work'
        profile = self.request['work']['operating_profile']
        profile['dispatch_decision'] = dict(transport='codex', role='mechanical',
            model='gpt-6-luna', effort='medium', reason='runtime choice')
        head = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], text=True).strip()
        self.request['work']['original_base'] = {'head': head}
        self.request['work']['step_identity'] = 'fixture-step'
        self.request['work']['selected_plan'] = {'steps': [{'identity': 'fixture-step', 'owned_paths': ['src']}]}
        profile['work_scope'] = dict(identity='fixture:work:1', kind='ImplementStep',
            purpose='Implement the issued work', base=head, candidate=None,
            acceptance=['fixture acceptance'], evidence=['fixture evidence'], resultType='GoalPhaseWorkResult',
            requiredPaths=['src'])
        with tempfile.TemporaryDirectory() as directory:
            artifact = Path(directory) / 'request.json'
            def prepare(facts):
                artifact.write_text(json.dumps(self.request), encoding='utf-8')
                return A.prepare(self.request, self.mapping, facts, ROOT, ROOT, request_artifact=str(artifact))
            selected = prepare(self.facts)
            self.assertEqual(selected['resolved']['candidate'], 'mechanical')
            self.assertEqual(selected['launch']['model'], 'gpt-6-luna')
            self.assertIn(head, selected['launch']['message'])
            facts = copy.deepcopy(self.facts)
            facts[0]['availability'] = 'unavailable'
            refused = prepare(facts)
            self.assertEqual(refused['status'], 'UNAVAILABLE')
            self.assertIsNone(refused.get('launch'))
            profile['dispatch_decision']['model'] = 'different'
            with self.assertRaisesRegex(ValueError, 'contradicts'):
                prepare(self.facts)
            profile['dispatch_decision']['source'] = 'textus-ai'
            profile['dispatch_decision']['model'] = 'configured-executor'
            profile['dispatch_decision']['effort'] = 'high'
            configured = dict(model='configured-executor', effort='high', availability='available',
                              source='fixture-capability')
            rerouted = prepare(self.facts + [configured])
            self.assertEqual(rerouted['launch']['model'], 'configured-executor')
            self.assertEqual(rerouted['resolved']['candidate'], 'mechanical')
            self.assertEqual(self.mapping['assignments']['mechanical']['model'], 'gpt-6-luna')
            self.assertEqual(A.restore(rerouted, self.request)['launch'], rerouted['launch'])

            # A concrete Textus role resolution also carries inherited launch fields.
            decision = profile['dispatch_decision']
            original_reason = decision['reason']
            decision['reason'] = 'Textus AI resolved the issued Codex role'
            decision['codex_launch'] = {'model': {'source': 'inherited'}, 'effort': {'source': 'inherited'}}
            resolved = prepare([configured])
            self.assertEqual(resolved['launch']['model'], 'configured-executor')
            self.assertEqual(resolved['launch']['reasoning_effort'], 'high')
            self.assertEqual(A.restore(resolved, self.request)['launch'], resolved['launch'])
            decision['reason'] = original_reason
            decision['role_resolution'] = 'resolved-role'
            decision['family_selection'] = dict(capability='textus-ai.codex-model-family-resolution.v1',
                family='luna', source='packaged', revision='textus-ai.model-families.v1', availability='available')
            typed = prepare([configured])
            self.assertEqual(typed['launch']['model'], 'configured-executor')
            self.assertEqual(A.restore(typed, self.request)['launch'], typed['launch'])
            decision['roleResolution'] = 'conflict'
            with self.assertRaisesRegex(ValueError, 'Contradictory aliases'):
                prepare([configured])
            del decision['roleResolution']
            del decision['role_resolution']
            del decision['family_selection']

            # New issued Work captures both fields, including explicit inheritance.
            decision = profile['dispatch_decision']
            for model, effort in ((None, None), ('gpt-6.2-sol', None), (None, 'high'), ('gpt-6.2-sol', 'high')):
                with self.subTest(model=model, effort=effort):
                    decision['codex_launch'] = {
                        key: {'source': 'host', 'value': value} if value is not None else {'source': 'inherited'}
                        for key, value in (('model', model), ('effort', effort))}
                    capability = dict(model=model, effort=effort, availability='available', source='host')
                    captured = prepare([capability])
                    launch = captured['launch']
                    self.assertEqual('model' in launch, model is not None)
                    self.assertEqual('reasoning_effort' in launch, effort is not None)
                    self.assertEqual(launch.get('model'), model)
                    self.assertEqual(launch.get('reasoning_effort'), effort)
                    self.assertEqual(A.restore(captured, self.request)['launch'], launch)
                    if model is None:
                        tampered = copy.deepcopy(captured)
                        tampered['launch']['model'] = 'unknown'
                        with self.assertRaises(ValueError):
                            A.restore(tampered, self.request)

    def test_release_caller_scope_binds_owned_paths_to_completed_steps(self):
        head = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], text=True).strip()
        work = self.request['work']
        work.update(kind='RepairStep', purpose='Repair the Release', original_base={'head': head},
                    completed=[{'step': 'first'}, {'step': 'second'}],
                    selected_plan={'steps': [{'identity': 'first', 'owned_paths': ['a', 'shared']},
                                             {'identity': 'second', 'owned_paths': ['shared', 'b']}]})
        scope = dict(identity='fixture:work:1', kind='RepairStep', purpose='Repair the Release',
                     base=head, candidate=None, acceptance=[], evidence=[],
                     resultType='GoalPhaseWorkResult', requiredPaths=['a', 'shared', 'b'])
        result = A.pinned_scope_references(self.request, scope, ROOT, retained_resource='sm-workflow-work:actual')
        self.assertEqual(result['requiredPaths'], scope['requiredPaths'])
        work['completed'].pop()
        with self.assertRaisesRegex(ValueError, 'crosses the issued assignment'):
            A.pinned_scope_references(self.request, scope, ROOT, retained_resource='sm-workflow-work:actual')

    def _launch_handoff_fixture(self, directory, pinned=True, work_kind='ImplementStep'):
        checkout = directory / 'admitted worktree'
        checkout.mkdir()
        git = ['git', '-C', str(checkout)]
        subprocess.run([*git, 'init', '-q'], check=True)
        (checkout / '.gitignore').write_text('target/\n', encoding='utf-8')
        (checkout / 'Owned.scala').write_text('object Owned\n', encoding='utf-8')
        subprocess.run([*git, 'add', '.gitignore', 'Owned.scala'], check=True)
        self._commit_launch_fixture(checkout, 'pinned work')
        head = subprocess.check_output([*git, 'rev-parse', 'HEAD'], text=True).strip()
        request, scope = self._codex_opportunity_request(checkout, phase=True)
        issued = request['issued_work_context']
        request['submit_session_id'] = issued['run_id']
        if pinned:
            work = request['work']
            work.update(kind=work_kind, purpose='Perform the issued work', original_base={'head': head},
                step_identity='fixture-step',
                selected_plan={'steps': [{'identity': 'fixture-step', 'owned_paths': ['Owned.scala']}]})
            tree = None
            if work_kind == 'ReviewStep':
                tree = subprocess.check_output([*git, 'rev-parse', 'HEAD^{tree}'], text=True).strip()
                work['candidate'] = {'head': head, 'tree': tree}
            scope['work_kind'] = work_kind
            scope['candidate'] = tree or ''
            profile = work['operating_profile']
            profile['dispatch_decision'] = dict(transport='codex', role='mechanical',
                model='gpt-6-luna', effort='medium', reason='runtime choice')
            profile['work_scope'] = dict(identity=issued['continuation_id'], kind=work_kind,
                purpose=work['purpose'], base=head, candidate=tree, acceptance=['fixture acceptance'],
                evidence=['fixture evidence'], resultType='GoalPhaseWorkResult', requiredPaths=['Owned.scala'])
        artifact = directory / 'request.json'
        artifact.write_text(json.dumps(request), encoding='utf-8')
        state = A.prepare(request, self.mapping, self.facts, ROOT, checkout, request_artifact=str(artifact))
        return checkout, request, state

    def _commit_launch_fixture(self, checkout, message):
        subprocess.run(['git', '-C', str(checkout), '-c', 'user.name=Fixture', '-c',
                        'user.email=fixture@example.test', 'commit', '--allow-empty', '-qm', message], check=True)

    def _historical_launch_stop(self, prepared):
        launch = prepared['launch']
        canonical = '/root/' + launch['task_name']
        omitted = 'Read-only search/file/Git inspection needed for the assignment is permitted.\n'
        self.assertIn(omitted, launch['message'])
        return {
            'continuationId': prepared['request']['issued_work_context']['continuation_id'],
            'firstLaunch': {'actualArguments': dict(launch, message=launch['message'].replace(omitted, '', 1)),
                            'toolResult': {'task_name': canonical},
                            'outcome': 'interrupted after the actual argument mismatch',
                            'confirmedAgentStatus': 'interrupted'},
            'secondLaunch': {'actualArguments': copy.deepcopy(launch),
                             'toolResult': f'agent path `{canonical}` already exists', 'outcome': 'rejected'},
            'worktreeStatus': '', 'nativeSubmission': 'none',
        }

    def _confirmed_launch_stop(self, state, worker):
        return {
            'schemaVersion': 'sm-workflow.interrupted-caller-launch.v1',
            'continuationId': state['request']['issued_work_context']['continuation_id'],
            'executorIdentity': worker,
            'confirmedAgentStatus': 'interrupted',
            'worktreeStatus': '',
            'nativeSubmission': 'none',
        }

    def _confirmed_name_collision(self, state):
        occupant = '/root/' + state['launch']['task_name']
        issued = state['request']['issued_work_context']
        return dict(continuationId=issued['continuation_id'], expectedRevision=issued['expected_revision'],
                    actualArguments=copy.deepcopy(state['launch']),
                    toolResult=f'agent path `{occupant}` already exists', executionStarted=False,
                    occupantIdentity=occupant, confirmedOccupantStatus='completed', nativeSubmission='none')

    def test_name_collision_should_reuse_exact_issue_at_its_latest_accepted_step(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given an accepted Step after the Phase base and a distinct unadmitted worker occupying the name.
            checkout, request, prepared = self._launch_handoff_fixture(Path(directory).resolve(), work_kind='ImplementStep')
            git = ['git', '-C', str(checkout)]
            (checkout / 'Owned.scala').write_text('object AcceptedOwned\n', encoding='utf-8')
            subprocess.run([*git, 'add', 'Owned.scala'], check=True)
            self._commit_launch_fixture(checkout, 'accepted prior step')
            head = subprocess.check_output([*git, 'rev-parse', 'HEAD'], text=True).strip()
            tree = subprocess.check_output([*git, 'rev-parse', 'HEAD^{tree}'], text=True).strip()
            request['work']['completed'] = [{'step': 'prior-step', 'commit': {'identity': head, 'tree': tree}}]
            artifact = Path(prepared['requestArtifact'])
            artifact.write_text(json.dumps(request), encoding='utf-8')
            prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout, request_artifact=str(artifact))
            claimed = A.claim_launch(prepared, request)
            denied = self._confirmed_name_collision(claimed)
            (checkout / 'Unrelated.md').write_text('Unrelated local work\n', encoding='utf-8')

            # When the caller submits the actual rejected launch at the still-issued frontier.
            recovered = A.retry_launch_name_collision(claimed, request, denied)

            # Then only its new name and handoff path change; the prior worker cannot supply a result.
            self.assertEqual(recovered['launch']['task_name'], claimed['launch']['task_name'] + '_retry_2')
            for key in ('agent_type', 'fork_turns', 'model', 'reasoning_effort'):
                self.assertEqual(recovered['launch'][key], claimed['launch'][key])
            self.assertEqual(recovered['request'], claimed['request'])
            self.assertEqual(recovered['attempts'], claimed['attempts'])
            self.assertEqual(recovered['launchHandoff']['nameCollision'], denied)
            self.assertEqual(Path(recovered['launchHandoff']['path']).read_bytes(),
                             Path(claimed['launchHandoff']['path']).read_bytes())
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.retry_launch_name_collision(claimed, request, denied)
            with self.assertRaisesRegex(ValueError, 'already claimed successor'):
                A.launched(claimed, claimed['launch'], {'task_name': denied['occupantIdentity']})
            with self.assertRaisesRegex(ValueError, 'canonical task'):
                A.launched(recovered, recovered['launch'], {'task_name': denied['occupantIdentity']})
            stopped = A.rejected(recovered, recovered['launch'], dict(
                kind='task-name-conflict', executionStarted=False, source='fixture second refusal'), self.facts)
            self.assertEqual(stopped['status'], 'STOPPED')
            self.assertEqual(stopped['launchHandoff']['nameCollision'], denied)
            worker = '/root/' + recovered['launch']['task_name']
            started = A.launched(A.restore(recovered, request), recovered['launch'], {'task_name': worker})
            result = A.complete(started, worker, {'outcome': 'completed', 'summary': 'Fixture worker return'})
            self.assertEqual(A.restore(result, request), result)

    def test_name_collision_should_refuse_crossed_or_unconfirmed_launch_and_owned_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given the actual claim and the exact collision response in an isolated repository.
            checkout, request, prepared = self._launch_handoff_fixture(Path(directory).resolve(), work_kind='ImplementStep')
            claimed = A.claim_launch(prepared, request)
            stop = self._confirmed_name_collision(claimed)

            # When the observation crosses the issue or fails to establish nonexecution.
            for changes in ({'expectedRevision': '0'}, {'executionStarted': True}, {'confirmedOccupantStatus': 'running'},
                            {'toolResult': 'timeout'}, {'nativeSubmission': 'present'},
                            {'actualArguments': dict(claimed['launch'], message='changed')}):
                # Then no replacement launch is claimed.
                with self.subTest(changes=list(changes)), self.assertRaisesRegex(ValueError, 'exact unstarted'):
                    A.retry_launch_name_collision(claimed, request, dict(stop, **changes))
            (checkout / 'Owned.scala').write_text('object Unattributed\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'unchanged owned paths'):
                A.retry_launch_name_collision(claimed, request, stop)
            self.assertFalse(A._launch_handoff_path(claimed, started_retry=True).exists())

    def test_claim_should_retain_complete_instructions_and_accept_one_exact_launch(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given one issued request retained through two independently prepared artifact paths.
            directory = Path(directory).resolve()
            checkout, request, prepared = self._launch_handoff_fixture(directory)
            alternate = directory / 'alternate-request.json'
            alternate.write_text(json.dumps(request), encoding='utf-8')
            other = A.prepare(request, self.mapping, self.facts, ROOT, checkout, request_artifact=str(alternate))

            def claim(state):
                try:
                    return A.claim_launch(state, request)
                except ValueError as error:
                    self.assertIn('already exists', str(error))
                    return None

            # When both callers try to consume the same captured fallback slot.
            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                possible = list(pool.map(claim, (prepared, other)))
            claims = [result for result in possible if result is not None]
            # Then one launch can be emitted, and the original message is byte-exact on disk.
            self.assertEqual(len(claims), 1)
            claimed = claims[0]
            launch = claimed['launch']
            full = claimed['launchHandoff']['fullLaunch']
            path = Path(claimed['launchHandoff']['path'])
            self.assertIn(str(path), launch['message'])
            self.assertLess(len(launch['message']), len(full['message']))
            self.assertEqual(full, (prepared if possible[0] is not None else other)['launch'])
            self.assertEqual(path.read_bytes(), full['message'].encode('utf-8'))
            self.assertIn(A.LEGACY_READ_ONLY_INSPECTION.encode(), path.read_bytes())
            self.assertEqual(path.stat().st_mode & 0o777, 0o600)
            with self.assertRaises(ValueError):
                A.claim_launch(claimed, request)

            # When the recorded launch arguments, returned identity or on-disk instructions cross the claim.
            worker = '/root/' + launch['task_name']
            for key in ('task_name', 'model', 'reasoning_effort', 'message'):
                with self.assertRaises(ValueError):
                    A.launched(claimed, dict(launch, **{key: 'different'}), {'task_name': worker})
            with self.assertRaisesRegex(ValueError, 'canonical task'):
                A.launched(claimed, launch, {'task_name': '/root/different'})
            path.write_bytes(b'edited handoff')
            with self.assertRaisesRegex(ValueError, 'exact private instructions'):
                A.launched(claimed, launch, {'task_name': worker})
            path.write_bytes(full['message'].encode('utf-8'))

            # Then the exact observation starts work, and collection survives ordinary task-file cleanup.
            started = A.launched(claimed, launch, {'task_name': worker})
            path.unlink()
            returned = A.complete(A.restore(started, request), worker, {'outcome': 'completed', 'summary': 'Fixture edit'})
            self.assertEqual(A.restore(returned, request), returned)
            self.assertEqual(returned['semanticResult']['outcome'], 'completed')

    def test_claim_should_preserve_confirmed_unstarted_fallback(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given an artifact-backed review without a fixed runtime assignment.
            _, request, prepared = self._launch_handoff_fixture(Path(directory).resolve(), pinned=False)
            claimed = A.claim_launch(prepared, request)
            self.assertIn('This is read-only work. Do not edit files.', claimed['launch']['message'])

            # When the actual selected model is conclusively unavailable before execution.
            next_prepared = A.rejected(claimed, claimed['launch'],
                {'kind': 'model-effort-unavailable', 'executionStarted': False, 'source': 'fixture'}, self.facts)
            # Then the normal next candidate keeps its own claim slot and the first prompt remains retained.
            self.assertNotIn('launchHandoff', next_prepared)
            next_claim = A.claim_launch(next_prepared, request)
            self.assertNotEqual(next_claim['launchHandoff']['path'], claimed['launchHandoff']['path'])
            self.assertTrue(Path(claimed['launchHandoff']['path']).is_file())
            self.assertEqual(len(next_claim['attempts']), 1)

    def test_retry_should_retain_interruption_and_reuse_work_under_a_distinct_task_name(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given the legacy prepared prompt, exact omission, confirmed interruption and observed name collision.
            directory = Path(directory).resolve()
            checkout, request, prepared = self._launch_handoff_fixture(directory)
            stop = self._historical_launch_stop(prepared)
            with self.assertRaises(ValueError):
                A.launched(prepared, stop['firstLaunch']['actualArguments'], stop['firstLaunch']['toolResult'])

            # When the exact retained stop is used against that still-clean candidate.
            claimed, stderr = self._codex_transition_cli(directory, 'retry_interrupted_launch',
                state=prepared, request=request, stop=stop)
            # Then the same selected work gets one distinct name and the actual prior stop is retained.
            self.assertEqual(stderr, '')
            launch = claimed['launch']
            self.assertNotEqual(launch['task_name'], prepared['launch']['task_name'])
            self.assertEqual(claimed['launchHandoff']['interruption'], stop)
            self.assertEqual(claimed['launchHandoff']['fullLaunch'], prepared['launch'])
            for key in ('request', 'pinnedWork', 'resolved', 'attempts', 'role'):
                self.assertEqual(claimed[key], prepared[key])
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.retry_interrupted_launch(prepared, request, stop)
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.claim_launch(prepared, request)
            with self.assertRaisesRegex(ValueError, 'canonical task'):
                A.launched(claimed, launch, stop['firstLaunch']['toolResult'])
            worker = '/root/' + launch['task_name']
            started = A.launched(claimed, launch, {'task_name': worker})
            returned = A.complete(started, worker, {'outcome': 'completed', 'summary': 'Fixture edit'})
            self.assertEqual(A.restore(returned, request), returned)
            outcome_log = checkout / 'target/sm-workflow/logs/codex-ai-opportunities.jsonl'
            rows = [json.loads(line) for line in outcome_log.read_text(encoding='utf-8').splitlines()]
            self.assertEqual([row['event'] for row in rows], ['launched', 'result'])
            self.assertEqual({row['attempt'] for row in rows}, {stop['continuationId'] + ':codex:1:retry:2'})
            self.assertEqual({row['continuation'] for row in rows}, {stop['continuationId']})

    def test_recovered_retry_should_retain_the_predecessor_on_confirmed_nonstart(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given a recovered legacy launch pinned to one runtime-selected role.
            _, request, prepared = self._launch_handoff_fixture(Path(directory).resolve())
            stop = self._historical_launch_stop(prepared)
            claimed = A.retry_interrupted_launch(prepared, request, stop)
            # When the new launch has a typed confirmed nonstart.
            refused = A.rejected(claimed, claimed['launch'],
                {'kind': 'model-effort-unavailable', 'executionStarted': False, 'source': 'fixture'}, self.facts)
            # Then the finite selection is exhausted and the observed predecessor remains in the attempt.
            self.assertEqual(refused['status'], 'UNAVAILABLE')
            self.assertIsNone(refused['launch'])
            self.assertNotIn('launchHandoff', refused)
            attempt = refused['attempts'][0]
            self.assertEqual(attempt['interruptedLaunch'],
                {'interruption': stop, 'fullLaunch': prepared['launch']})
            self.assertEqual(A.restore(refused, request), refused)

    def test_started_claim_should_recover_only_once_with_the_exact_prior_worker_receipt(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given a correctly claimed launch and a separately confirmed interrupted worker.
            directory = Path(directory).resolve()
            checkout, request, prepared = self._launch_handoff_fixture(directory)
            initial = A.claim_launch(prepared, request)
            worker = '/root/' + initial['launch']['task_name']
            tool_return = {'task_name': worker}
            started = A.launched(initial, initial['launch'], tool_return)
            stop = self._confirmed_launch_stop(started, worker)

            # When the caller claims a retry under the same still-clean issued work.
            retry, stderr = self._codex_transition_cli(directory, 'retry_interrupted_launch',
                state=started, request=request, stop=stop)
            # Then the prior observation is retained and one distinct launch can be observed.
            self.assertEqual(stderr, '')
            self.assertEqual(retry['launchHandoff']['interruption'],
                {'stop': stop, 'actualArguments': initial['launch'], 'toolResult': tool_return})
            self.assertNotEqual(retry['launchHandoff']['path'], initial['launchHandoff']['path'])
            self.assertEqual(retry['launchHandoff']['fullLaunch'], initial['launchHandoff']['fullLaunch'])
            self.assertEqual(retry['launch']['task_name'], initial['launch']['task_name'] + '_retry_2')
            for key in ('request', 'pinnedWork', 'resolved', 'attempts', 'role'):
                self.assertEqual(retry[key], started[key])
            self.assertEqual(A.restore(retry, request), retry)
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.retry_interrupted_launch(copy.deepcopy(started), request, stop)
            with self.assertRaisesRegex(ValueError, 'already claimed successor'):
                A.complete(started, worker, {'outcome': 'completed', 'summary': 'Stale original return'})
            next_worker = '/root/' + retry['launch']['task_name']
            next_started = A.launched(retry, retry['launch'], {'task_name': next_worker})
            with self.assertRaisesRegex(ValueError, 'without a prior recovery'):
                A.retry_interrupted_launch(next_started, request, self._confirmed_launch_stop(next_started, next_worker))
            returned = A.complete(next_started, next_worker, {'outcome': 'completed', 'summary': 'Fixture edit'})
            self.assertEqual(A.restore(returned, request), returned)
            outcome_log = checkout / 'target/sm-workflow/logs/codex-ai-opportunities.jsonl'
            rows = [json.loads(line) for line in outcome_log.read_text(encoding='utf-8').splitlines()]
            identity = stop['continuationId'] + ':codex:1'
            self.assertEqual([(row['attempt'], row['event']) for row in rows],
                [(identity, 'launched'), (identity + ':retry:2', 'launched'), (identity + ':retry:2', 'result')])

    def test_started_claim_should_refuse_live_unknown_returned_crossed_and_dirty_attempts(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given the exact claimed launch and its genuine tool configuration.
            checkout, request, prepared = self._launch_handoff_fixture(Path(directory).resolve())
            initial = A.claim_launch(prepared, request)
            worker = '/root/' + initial['launch']['task_name']
            started = A.launched(initial, initial['launch'], {'task_name': worker})
            stop = self._confirmed_launch_stop(started, worker)

            # When the stop, issued work, prior outcome, or actual workspace contradicts clean interruption.
            refused = (dict(stop, confirmedAgentStatus='running'), dict(stop, confirmedAgentStatus='unknown'),
                       dict(stop, executorIdentity='/root/different'), dict(stop, nativeSubmission='submitted'),
                       dict(stop, continuationId='different'))
            for crossed in refused:
                with self.assertRaises(ValueError):
                    A.retry_interrupted_launch(started, request, crossed)
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(initial, request, stop)
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(A.uncertain(started, worker, 'failed to observe'), request, stop)
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(A.complete(started, worker, {'outcome': 'completed'}), request, stop)
            changed = copy.deepcopy(request)
            changed['issued_work_context']['expected_revision'] = '3'
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(started, changed, stop)
            (checkout / 'Owned.scala').write_text('object Changed\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'clean pinned'):
                A.retry_interrupted_launch(started, request, stop)
            # Then only the original launch handoff exists.
            self.assertEqual(list((checkout / 'target/sm-workflow/tasks').glob('codex-launch-*.txt')),
                [Path(initial['launchHandoff']['path'])])

    def test_started_claim_should_recover_a_pinned_independent_review_with_a_clean_candidate(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given a correctly launched independent review pinned to the clean Git tree.
            _, request, prepared = self._launch_handoff_fixture(Path(directory).resolve(), work_kind='ReviewStep')
            initial = A.claim_launch(prepared, request)
            worker = '/root/' + initial['launch']['task_name']
            started = A.launched(initial, initial['launch'], {'task_name': worker})
            stop = self._confirmed_launch_stop(started, worker)
            # When the caller claims the confirmed interrupted review's successor.
            retry = A.retry_interrupted_launch(started, request, stop)
            # Then the retry retains the same candidate and independent read-only role.
            self.assertEqual(retry['pinnedWork'], initial['pinnedWork'])
            self.assertIn('This is read-only work. Do not edit files.', retry['launch']['message'])
            with self.assertRaisesRegex(ValueError, 'already claimed successor'):
                A.complete(started, worker, {'outcome': 'accept'})
            next_worker = '/root/' + retry['launch']['task_name']
            next_started = A.launched(retry, retry['launch'], {'task_name': next_worker})
            returned = A.complete(next_started, next_worker, {'outcome': 'accept'})
            self.assertEqual(A.restore(returned, request)['semanticResult']['outcome'], 'accept')

    def test_retry_should_refuse_uncertain_crossed_submitted_dirty_or_moved_work(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given the saved stopped attempt and its exact issued work.
            checkout, request, prepared = self._launch_handoff_fixture(Path(directory).resolve())
            stop = self._historical_launch_stop(prepared)

            # When evidence is incomplete, crossed, or identifies a native submission.
            invalid = [dict(stop, worktreeStatus=' M Owned.scala'), dict(stop, nativeSubmission='submitted'),
                       dict(stop, continuationId='different-work'),
                       dict(stop, firstLaunch=dict(stop['firstLaunch'], confirmedAgentStatus='unknown')),
                       dict(stop, firstLaunch=dict(stop['firstLaunch'], toolResult={'task_name': '/root/different'})),
                       dict(stop, secondLaunch=dict(stop['secondLaunch'], toolResult='launch uncertain'))]
            for key in ('task_name', 'model', 'reasoning_effort', 'message'):
                first = stop['firstLaunch']
                invalid.append(dict(stop, firstLaunch=dict(first,
                    actualArguments=dict(first['actualArguments'], **{key: 'different'}))))
            for crossed in invalid:
                with self.assertRaises(ValueError):
                    A.retry_interrupted_launch(prepared, request, crossed)
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(dict(prepared, semanticResult={'outcome': 'completed'}), request, stop)
            crossed_request = copy.deepcopy(request)
            crossed_request['issued_work_context']['expected_revision'] = '3'
            with self.assertRaises(ValueError):
                A.retry_interrupted_launch(prepared, crossed_request, stop)

            # When the original artifact, clean tracked/untracked state or pinned HEAD no longer matches.
            artifact = Path(prepared['requestArtifact'])
            artifact.write_text(json.dumps(crossed_request), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'retained public Request'):
                A.retry_interrupted_launch(prepared, request, stop)
            artifact.write_text(json.dumps(request), encoding='utf-8')
            owned = checkout / 'Owned.scala'
            owned.write_text('object Changed\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'clean pinned'):
                A.retry_interrupted_launch(prepared, request, stop)
            owned.write_text('object Owned\n', encoding='utf-8')
            untracked = checkout / 'untracked'
            untracked.touch()
            with self.assertRaisesRegex(ValueError, 'clean pinned'):
                A.retry_interrupted_launch(prepared, request, stop)
            untracked.unlink()
            self._commit_launch_fixture(checkout, 'new HEAD on same tree')
            with self.assertRaisesRegex(ValueError, 'clean pinned'):
                A.retry_interrupted_launch(prepared, request, stop)
            # Then no launch handoff was created for any of the rejected causes.
            self.assertFalse((checkout / 'target').exists())

    def test_bounded_native_dispatch_pins_fresh_and_retained_work(self):
        with tempfile.TemporaryDirectory() as directory:
            checkout = Path(directory).resolve()
            subprocess.run(['git', '-C', str(checkout), 'init', '-q'], check=True)
            subprocess.run(['git', '-C', str(checkout), '-c', 'user.name=Fixture', '-c',
                            'user.email=fixture@example.test', 'commit', '--allow-empty', '-qm', 'fixture'], check=True)
            historical_head = subprocess.check_output(
                ['git', '-C', str(checkout), 'rev-parse', 'HEAD'], text=True).strip()
            historical_tree = subprocess.check_output(
                ['git', '-C', str(checkout), 'rev-parse', 'HEAD^{tree}'], text=True).strip()
            subprocess.run(['git', '-C', str(checkout), '-c', 'user.name=Fixture', '-c',
                            'user.email=fixture@example.test', 'commit', '--allow-empty', '-qm', 'authorized successor'],
                           check=True)
            base = subprocess.check_output(['git', '-C', str(checkout), 'rev-parse', 'HEAD'], text=True).strip()
            artifact = checkout / 'request.json'

            for fresh in (True, False):
                with self.subTest(fresh=fresh):
                    request = copy.deepcopy(self.request)
                    session = 'delegate:fixture:destination'
                    continuation = session + ':standalone:3'
                    result_type = 'DelegateTaskWorkResult'
                    profile = request['work']['operating_profile']
                    profile['dispatch_decision'] = dict(transport='codex', role='mechanical',
                        model='gpt-6-luna', effort='medium', reason='retained runtime choice')
                    scope = dict(identity=continuation, kind='implementation', purpose='Implement bounded work',
                        base=base, candidate=None, acceptance=['fixture acceptance'], evidence=['fixture@1'],
                        result_type=result_type, required_paths=['src/Core.scala'])
                    profile['work_scope'] = scope
                    context = copy.deepcopy(profile)
                    if not fresh:
                        del context['work_scope']
                    request.update(result_type=result_type, submit_session_id=session)
                    request['issued_work_context'].update(run_id=session, continuation_id=continuation,
                        expected_revision='3', completion_operation={'operation': 'submitDelegateTaskWorkResult'},
                        result_type=result_type, context={'operating_profile': context})
                    request['work'].update(kind='Implement', session=session, source_revision='2',
                        dispatch_root=str(checkout), state={'stage': 'Implement', 'candidate': None, 'input': {
                            'task': {'source_kind': 'direct'}, 'delegation': {'role': 'destination'},
                            'objective': scope['purpose'], 'owned_paths': scope['required_paths'][:],
                            'conditions': scope['acceptance'][:], 'source_references': [{'identity': 'fixture', 'revision': '1'}]}})
                    reference = {'schema_version': 'sm-workflow.retained-work-reference.v1', 'session_id': session,
                        'identity': continuation, 'revision': '3', 'resource': 'sm-workflow-work:actual'}
                    detail = dict(availability='available', reference=reference, response=request)

                    def prepare(actual):
                        artifact.write_text(json.dumps(actual), encoding='utf-8')
                        return A.prepare(actual, self.mapping, self.facts, ROOT, checkout, request_artifact=str(artifact))

                    prepared = prepare(detail)
                    self.assertEqual(prepared['launch']['model'], 'gpt-6-luna')
                    self.assertEqual(prepared['pinnedWork']['baseCommit'], base)
                    self.assertEqual(prepared['pinnedWork']['requiredPaths'], ['src/Core.scala'])
                    self.assertEqual(A.restore(prepared, detail), prepared)
                    self.assertEqual('work_scope' in request['issued_work_context']['context']['operating_profile'], fresh)
                    changed = copy.deepcopy(detail)
                    changed['response']['work']['state']['input']['owned_paths'].append('foreign.scala')
                    with self.assertRaisesRegex(ValueError, 'crosses its admitted workspace or inputs'):
                        prepare(changed)
                    changed = copy.deepcopy(detail)
                    changed['response']['work']['dispatch_root'] = str(checkout.parent)
                    with self.assertRaisesRegex(ValueError, 'crosses its admitted workspace or inputs'):
                        prepare(changed)
                    changed = copy.deepcopy(detail)
                    del changed['response']['work']['operating_profile']['work_scope']
                    with self.assertRaisesRegex(ValueError, 'requires its captured typed scope'):
                        prepare(changed)
                    changed = copy.deepcopy(detail)
                    changed['reference']['revision'] = '4'
                    with self.assertRaisesRegex(ValueError, 'crosses its issued identity'):
                        prepare(changed)
                    changed = copy.deepcopy(detail)
                    response = changed['response']
                    response['work']['operating_profile']['work_scope']['base'] = '0' * len(base)
                    if fresh:
                        response['issued_work_context']['context']['operating_profile']['work_scope']['base'] = '0' * len(base)
                    with self.assertRaisesRegex(ValueError, 'workspace HEAD differs'):
                        prepare(changed)

                    repair = copy.deepcopy(detail)
                    response = repair['response']
                    work = response['work']
                    work['kind'] = 'Repair'
                    work['state'].update(stage='Repair', candidate={'head': historical_head, 'tree': historical_tree})
                    repair_scope = work['operating_profile']['work_scope']
                    repair_scope['kind'] = 'Repair'
                    issued_profile = response['issued_work_context']['context']['operating_profile']
                    if fresh:
                        issued_profile['work_scope'] = copy.deepcopy(repair_scope)
                    pins = A.pinned_scope_references(repair, repair_scope, str(checkout),
                                                     retained_resource='sm-workflow-work:actual', require_current=True)
                    self.assertEqual((pins['baseCommit'], pins['candidateTree']), (base, None))
                    repair_scope['candidate'] = historical_tree
                    if fresh:
                        issued_profile['work_scope'] = copy.deepcopy(repair_scope)
                    with self.assertRaisesRegex(ValueError, 'crosses its admitted workspace or inputs'):
                        A.pinned_scope_references(repair, repair_scope, str(checkout), require_current=True)

                    if fresh:
                        fix = copy.deepcopy(detail)
                        response = fix['response']
                        work = response['work']
                        work['kind'] = work['state']['stage'] = 'Repair'
                        work['state']['input']['task'] = None
                        work['state']['input']['delegation'] = None
                        result_type = 'StandaloneFixWorkResult'
                        response['result_type'] = result_type
                        issued = response['issued_work_context']
                        issued['result_type'] = result_type
                        issued['completion_operation']['operation'] = 'submitStandaloneFixWorkResult'
                        scope = work['operating_profile']['work_scope']
                        scope['kind'] = 'Repair'
                        scope['result_type'] = result_type
                        branch = subprocess.check_output(['git', '-C', str(checkout), 'branch', '--show-current'], text=True).strip()
                        tree = subprocess.check_output(['git', '-C', str(checkout), 'rev-parse', 'HEAD^{tree}'], text=True).strip()
                        boundary = {'branch': branch, 'index_tree': tree, 'source': {'dirty': [], 'dirtyContents': []}}
                        work['operating_profile']['fix_workspace'] = boundary
                        issued['context']['operating_profile'] = copy.deepcopy(work['operating_profile'])
                        artifact.unlink(missing_ok=True)
                        A.pinned_scope_references(fix, scope, str(checkout), require_current=True)
                        (checkout / 'outside').write_text('foreign', encoding='utf-8')
                        with self.assertRaisesRegex(ValueError, 'status differs'):
                            A.pinned_scope_references(fix, scope, str(checkout), require_current=True)
                        (checkout / 'outside').unlink()
                        source = checkout / 'src' / 'Core.scala'
                        source.parent.mkdir()
                        source.write_bytes(b'actual unstaged bytes\n')
                        source_evidence = {'dirty': [{'index': '?', 'worktree': '?', 'path': 'src/Core.scala', 'renamedFrom': None}],
                            'dirtyContents': [{'path': 'src/Core.scala', 'byteCount': source.stat().st_size,
                                               'sha256': hashlib.sha256(source.read_bytes()).hexdigest()}]}
                        work['operating_profile']['fix_workspace']['source'] = source_evidence
                        issued['context']['operating_profile'] = copy.deepcopy(work['operating_profile'])
                        A.pinned_scope_references(fix, scope, str(checkout), require_current=True)
                        projected = issued['context']['operating_profile']['fix_workspace']
                        projected['indexTree'] = projected.pop('index_tree')
                        projected['source']['dirty_contents'] = projected['source'].pop('dirtyContents')
                        projected['source']['dirty'][0]['renamed_from'] = projected['source']['dirty'][0].pop('renamedFrom')
                        projected['source']['dirty_contents'][0]['byte_count'] = projected['source']['dirty_contents'][0].pop('byteCount')
                        A.pinned_scope_references(fix, scope, str(checkout), require_current=True)
                        source.write_bytes(b'altered unstaged bytes\n')
                        with self.assertRaisesRegex(ValueError, 'source bytes differ'):
                            A.pinned_scope_references(fix, scope, str(checkout), require_current=True)
                        source.unlink()
                        source.parent.rmdir()
                        issued['context']['operating_profile']['fix_workspace']['branch'] = 'different'
                        with self.assertRaisesRegex(ValueError, 'workspace differs'):
                            A.pinned_scope_references(fix, scope, str(checkout), require_current=True)

    def test_subscription_capabilities_preserve_real_facts_without_discovery(self):
        exchange = {'schema': 'codex.caller-tool-exchange.v1', 'directReply': {'actual': True}}
        facts = [{'model': 'gpt-6.1-sol', 'effort': 'medium', 'availability': 'available', 'source': 'actual-tool'}]
        attached = A.attach_subscription_capabilities(exchange, facts)
        self.assertEqual(attached['capabilityObservations'], facts)
        self.assertNotIn('capabilityObservations', exchange)
        with self.assertRaises(ValueError):
            A.attach_subscription_capabilities(attached, facts)
        with self.assertRaises(ValueError):
            A.attach_subscription_capabilities(exchange, [dict(facts[0], availability='assumed')])

    def test_subscription_claim_consumption_is_exclusive_and_reopen_safe(self):
        ack = {'schemaVersion': 'sm-workflow.strategic-claim-ack.v1', 'status': 'claimed',
               'sessionId': 'session', 'strategyReference': 'sm-workflow-strategy-attempt:ref',
               'attemptIdentity': 'work:strategic-design:44', 'sourceRevision': '40',
               'pendingRevision': '41', 'claimRevision': '42', 'callerIdentity': 'caller',
               'participantIdentity': 'participant', 'designInput': json.dumps({
                   'schema': 'sm-workflow.subscription-design-input.v1', 'session': 'session',
                   'attempt': 'work:strategic-design:44', 'context': {}, 'ownedPaths': [], 'mandatoryValidation': []})}
        pending = {k: ack[k] for k in ('sessionId', 'strategyReference', 'attemptIdentity', 'sourceRevision', 'callerIdentity')}
        pending.update(currentRevision='42', continuation='work', expectedRevision='44',
                       model='gpt-6.1-sol', entitlement='codex-subscription')
        weekly = dict(verified=True, eligible=True, reference='actual-usage', observedAt=100,
                      resetAt=200, maximumAge=20, utilization=0.2, ceiling=0.8)
        launch = dict(model='gpt-6.1-sol', task_name='fixture', message=ack['designInput'])
        with tempfile.TemporaryDirectory() as directory:
            def attempt():
                try:
                    return A.subscription_prepare(ack, pending, weekly, 110, launch, directory)
                except ValueError:
                    return None
            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                results = list(pool.map(lambda _: attempt(), range(2)))
            successes = [result for result in results if result is not None]
            self.assertEqual(len(successes), 1)
            record = Path(directory) / successes[0]['claimRecord']
            self.assertEqual(record.stat().st_mode & 0o777, 0o600)
            self.assertEqual(json.loads(record.read_text())['state'], successes[0]['state'])
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.subscription_prepare(ack, pending, weekly, 110, launch, directory)
            record.write_text('')
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.subscription_prepare(ack, pending, weekly, 110, launch, directory)
            record.write_text('{partial')
            with self.assertRaisesRegex(ValueError, 'already exists'):
                A.subscription_prepare(ack, pending, weekly, 110, launch, directory)

    def test_subscription_claim_dispatch_preserves_actual_return_and_refuses_reuse(self):
        ack = {'schemaVersion': 'sm-workflow.strategic-claim-ack.v1', 'status': 'claimed',
               'sessionId': 'session', 'strategyReference': 'sm-workflow-strategy-attempt:ref',
               'attemptIdentity': 'work:strategic-design:44', 'sourceRevision': '40',
               'pendingRevision': '41', 'claimRevision': '42', 'callerIdentity': 'caller',
               'participantIdentity': 'participant', 'designInput': json.dumps({
                   'schema': 'sm-workflow.subscription-design-input.v1', 'session': 'session',
                   'attempt': 'work:strategic-design:44', 'context': {}, 'ownedPaths': [], 'mandatoryValidation': []})}
        pending = {k: ack[k] for k in ('sessionId', 'strategyReference', 'attemptIdentity', 'sourceRevision', 'callerIdentity')}
        pending.update(currentRevision='42', continuation='work', expectedRevision='44',
                       model='gpt-6.1-sol', entitlement='codex-subscription')
        weekly = dict(verified=True, eligible=True, reference='actual-usage', observedAt=100,
                      resetAt=200, maximumAge=20, utilization=0.2, ceiling=0.8)
        launch = dict(model='gpt-6.1-sol', task_name='fixture', message=ack['designInput'])
        state = A.prepare_subscription_design(ack, pending, weekly, 110, launch, [])
        design = dict(json.loads(ack['designInput']), reasoningEffort='high')
        typed_ack = dict(ack, designInput=json.dumps(design))
        typed_launch = dict(launch, message=typed_ack['designInput'], reasoning_effort='high')
        A.prepare_subscription_design(typed_ack, pending, weekly, 110, typed_launch, [])
        with self.assertRaisesRegex(ValueError, 'reasoning effort selected'):
            A.prepare_subscription_design(typed_ack, pending, weekly, 110,
                                          dict(typed_launch, reasoning_effort='medium'), [])
        with self.assertRaisesRegex(ValueError, 'already consumed'):
            A.prepare_subscription_design(ack, pending, weekly, 110, launch, state['consumedClaims'])
        for changed in (dict(pending, currentRevision='43'), dict(pending, sessionId='foreign'),
                        dict(pending, strategyReference='sm-workflow-strategy-attempt:other')):
            with self.assertRaises(ValueError):
                A.prepare_subscription_design(ack, changed, weekly, 110, launch, [])
        with self.assertRaises(ValueError):
            A.prepare_subscription_design(ack, pending, weekly, 121, launch, [])
        with self.assertRaises(ValueError):
            A.prepare_subscription_design(dict(ack, status='already-claimed'), pending, weekly, 110, launch, [])
        started = A.subscription_design_launched(state, launch, {'task_name': 'actual-worker'})
        raw = '{"directive":"unchanged"}\n'
        receipt = A.subscription_design_receipt(started, 'actual-worker', 'terminal-item', raw)
        self.assertEqual(receipt['rawObservation']['directiveBytes'], raw)
        self.assertIsNone(receipt['rawObservation']['observed'])
        self.assertEqual(receipt['launchIdentity'], 'actual-worker')
        self.assertEqual(A.subscription_design_receipt(started, 'actual-worker', 'terminal-item', None)['outcome'], 'unknown')
        with self.assertRaises(ValueError):
            A.subscription_design_receipt(started, 'other-worker', 'terminal-item', raw)
        with self.assertRaises(ValueError):
            A.subscription_design_launched(started, launch, {'task_name': 'second-worker'})

    def test_caller_route_observation_keeps_issued_snapshot_separate(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['session_id'] = 'fixture-session'
        request['issued_work_context']['run_id'] = 'fixture-session'
        state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        observed = A.caller_route_observation(state)
        self.assertEqual(observed['source'], 'fixture-parent')
        self.assertEqual(observed['revision'], 2)
        submission = {'result': {'outcome': 'completed'}}
        prepared = A.submission_with_caller_route(state, submission)
        self.assertEqual(prepared['callerRouteObservation'], observed)
        self.assertNotIn('callerRouteObservation', submission)
        self.assertEqual(observed['state']['routeSelection'], state['routeSelection'])
        self.assertNotIn('launch', observed['state'])
        observed['state']['status'] = 'changed'
        self.assertNotEqual(observed['state']['status'], state['status'])
        state.pop('routeSelection')
        with self.assertRaises(ValueError):
            A.caller_route_observation(state)

    def test_caller_route_observation_omits_provider_content_and_secrets(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['session_id'] = 'fixture-session'
        request['issued_work_context']['run_id'] = 'fixture-session'
        state = {'schema': 'sm-workflow.api-review-attempt.v1', 'status': 'RETURNED', 'request': request,
                 'routeSelection': {'schema': 'sm-workflow.caller-route-selection.v1', 'session': 'fixture-session',
                    'continuation': 'fixture:work:1', 'kind': 'ReviewStep', 'route': 'openai-daily',
                    'disposition': 'selected', 'reason': 'verified-daily-reservation', 'body': 'route-secret'},
                 'arguments': {'input': {'boundedTask': True, 'attemptIdentity': 'attempt', 'body': 'request-secret'}},
                 'response': {'attemptIdentity': 'attempt', 'continuationId': 'fixture:work:1', 'provider': 'openai',
                    'result': {'summary': 'response-secret'}, 'metadata': {'ai.execution.provider': 'openai',
                    'ai.usage.reservation_basis': 'verified-daily-reservation', 'ai.usage.model_group': 'openai-daily-group-1',
                    'providerHttp.body': 'body-secret', 'token': 'token-secret', 'nested': {'secret': 'nested-secret'}}}}
        compact = A.caller_route_observation(state)['state']
        encoded = json.dumps(compact)
        for secret in ('route-secret', 'request-secret', 'response-secret', 'body-secret', 'token-secret', 'nested-secret'):
            self.assertNotIn(secret, encoded)
        self.assertEqual(compact['response']['metadata'], {'ai.execution.provider': 'openai',
            'ai.usage.reservation_basis': 'verified-daily-reservation', 'ai.usage.model_group': 'openai-daily-group-1'})
        state['response']['metadata']['ai.usage.model_group'] = {'secret': 'not-a-scalar'}
        with self.assertRaises(ValueError):
            A.caller_route_observation(state)

    def test_supplied_review_binds_actual_work_and_uses_fresh_restricted_context(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        request['work']['checks_receipt'] = 'fixture:validation:1'
        request['work']['candidate'] = {'head': 'actual-head', 'tree': 'actual-tree'}
        request['work']['review'] = {'diff': 'diff --git a/a b/a\n+変更', 'checks': [{'identity': 'test'}]}
        request['work']['prior_history'] = 'must not be sent'
        files = [{'name': 'specification.md', 'content': 'Required behavior'}]
        package = A.review_package(request, files, True, 'caller-selected complete input')
        self.assertEqual(package['status'], 'READY')
        encoded = json.dumps(package['packet'], ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')
        self.assertEqual(package['bytes'], len(encoded))
        self.assertEqual(A.review_package(request, files, True, 'caller-selected complete input', len(encoded)),
                         dict(package, limit=len(encoded)))
        state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT, supplied_review=package)
        self.assertEqual(state['request'], request)
        self.assertEqual(state['launch']['fork_turns'], 'none')
        self.assertNotIn('Admitted working repository:', state['launch']['message'])
        self.assertIn('Do not read the repository', state['launch']['message'])
        self.assertIn('Required behavior', state['launch']['message'])
        self.assertNotIn('must not be sent', state['launch']['message'])
        self.assertEqual(A.restore(state, request), state)
        with self.assertRaisesRegex(ValueError, 'distinct actual executor'):
            A.launched(state, state['launch'], {'agent_id': 'fixture-parent'})
        started = A.launched(state, state['launch'], {'agent_id': 'fresh-reviewer'})
        uncertain = A.uncertain(started, 'fresh-reviewer', 'response lost after start')
        self.assertEqual(A.restore(uncertain, request)['status'], 'UNCERTAIN')
        with self.assertRaises(ValueError):
            A.resolve(uncertain, self.facts)
        recovered = A.complete(uncertain, 'fresh-reviewer', {'outcome': 'decision-needed', 'summary': 'Recovered', 'findings': []})
        self.assertEqual(recovered['status'], 'RETURNED')
        returned = A.complete(started, 'fresh-reviewer', {'outcome': 'decision-needed', 'summary': 'Needs evidence', 'findings': []})
        evidence = A.execution_evidence(returned, [{'identity': 'actual-result', 'revision': '1'}])
        self.assertEqual(evidence['execution']['executorContextIdentity'], 'fresh-reviewer')
        altered = copy.deepcopy(state)
        altered['suppliedReview']['packet']['files'][0]['content'] = 'changed'
        with self.assertRaisesRegex(ValueError, 'differs'):
            A.restore(altered, request)
        crossed = copy.deepcopy(request)
        crossed['work']['candidate']['tree'] = 'another-tree'
        with self.assertRaisesRegex(ValueError, 'differs'):
            A.prepare(crossed, self.mapping, self.facts, ROOT, ROOT, supplied_review=package)

    def test_standard_bounded_review_selection_requires_an_exact_ready_package(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        request['issued_work_context']['run_id'] = 'fixture-session'
        request['work']['checks_receipt'] = 'fixture:validation:1'
        request['work']['candidate'] = {'head': 'head', 'tree': 'tree'}
        request['work']['review'] = {'diff': 'diff', 'checks': [{'identity': 'check'}]}
        package = A.review_package(request, [{'name': 'spec', 'content': 'required'}], True, 'complete')
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'package.json'
            path.write_text(json.dumps(package['packet'], ensure_ascii=False, sort_keys=True,
                                       separators=(',', ':')), encoding='utf-8')
            enabled = dict(self.mapping, suppliedReviewApi='bounded')
            selected = A.prepare(request, enabled, self.facts, ROOT, ROOT,
                                 supplied_review=package, supplied_review_path=str(path))
            self.assertEqual(selected['status'], 'PREPARED')
            self.assertEqual(selected['operation'], 'GoalPhaseService.runGoalPhaseApiReview')
            self.assertTrue(selected['arguments']['input']['boundedTask'])
            disabled = dict(enabled)
            disabled.pop('suppliedReviewApi')
            ordinary = A.prepare(request, disabled, self.facts, ROOT, ROOT,
                                 supplied_review=package, supplied_review_path=str(path))
            self.assertIn('launch', ordinary)
            self.assertNotIn('operation', ordinary)
            unsuitable = A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
            self.assertIn('launch', unsuitable)
            path.write_text('{}', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'canonical'):
                A.prepare(request, enabled, self.facts, ROOT, ROOT,
                          supplied_review=package, supplied_review_path=str(path))

    def test_candidate_file_assembly_is_ordered_bounded_and_keeps_provenance_local(self):
        # Given an issued review and Git's actual candidate object responses.
        request = copy.deepcopy(self.request)
        request['result_type'] = request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        head, tree, a, b = '1' * 40, '2' * 40, '3' * 40, '4' * 40
        request['work'].update(candidate={'head': head, 'tree': tree}, checks_receipt='receipt',
                               review={'diff': 'diff', 'checks': [{'identity': 'test'}]})
        def git(argv, **kwargs):
            self.assertEqual(kwargs['env']['GIT_NO_LAZY_FETCH'], '1')
            self.assertEqual(kwargs['env']['GIT_NO_REPLACE_OBJECTS'], '1')
            args = argv[4:]
            if args[0] == 'rev-parse':
                output = (str(ROOT) + '\n').encode()
            elif args[0] == 'ls-tree':
                name = args[-1]
                blob = {'a.txt': a, 'b.txt': b}[name]
                output = ('100644 blob ' + blob + '\t' + name + '\0').encode()
            elif args[1] == '-t':
                output = b'commit\n' if args[-1] == head else b'tree\n'
            elif args[1] == '-s':
                output = b'1\n'
            else:
                output = {a: b'A', b: b'B'}[args[-1]]
            return mock.Mock(stdout=output)
        exclusions = [{'name': 'omitted.txt', 'reason': 'outside review scope'}]
        # When the caller selects files in either order from the candidate.
        with mock.patch.object(A.subprocess, 'run', side_effect=git):
            first = A.assemble_review_package(request, ROOT, ['b.txt', 'a.txt'], exclusions, True, 'scope reviewed')
            second = A.assemble_review_package(request, ROOT, ['a.txt', 'b.txt'], exclusions, True, 'scope reviewed')
            oversized = A.assemble_review_package(request, ROOT, ['a.txt', 'b.txt'], exclusions, True, 'scope reviewed', 1)
        # Then the separate staged tree is accepted, the v1 packet is stable,
        # and provenance remains outside the packet.
        self.assertEqual(first, second)
        self.assertEqual(first['status'], 'READY')
        self.assertEqual([f['name'] for f in first['suppliedReview']['packet']['files']], ['a.txt', 'b.txt'])
        self.assertEqual(first['provenance']['files'][0]['blob'], a)
        self.assertNotIn('provenance', first['suppliedReview']['packet'])
        self.assertEqual(oversized['reason'], 'files-too-large')
        self.assertEqual(A.assemble_review_package(request, ROOT, ['a.txt'], [], False, 'scope reviewed')['reason'],
                         'completeness-unconfirmed')
        self.assertEqual(A.assemble_review_package(request, ROOT, ['../a.txt'], [], True, 'scope reviewed')['reason'],
                         'invalid-resource-inventory')

    def test_supplied_review_compacts_receipts_and_retains_contract(self):
        request = copy.deepcopy(self.request)
        del request['retained_work']
        request['submit_session_id'] = 'fixture-run'
        request['result_type'] = request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        request['issued_work_context']['context'] = {'summary': 'Evaluate all required conditions'}
        request['work'].update(candidate={'head': 'head', 'tree': 'tree'}, checks_receipt='run:validation:1',
            step_identity='step', selected_plan={'effective_acceptance': {'conditions': ['required']}},
            purpose_repair={'identity': 'actual-contract'},
            issues={'issues': [{'identity': 'issue-1', 'source': 'REVIEW', 'status': 'OPEN', 'step': 'step', 'summary': 'x' * 2000, 'evidence_reference': 'run:old:1'}]},
            review={'diff': 'complete diff', 'checks': [{'identity': 'test', 'termination': 'exited',
                'exit_code': 0, 'sbt': {'kind': 'test', 'outcome': 'succeeded'}, 'stdout': 'x' * 600000}]})
        detail = {'availability': 'available', 'reference': {
            'schema_version': 'sm-workflow.retained-work-reference.v1', 'session_id': 'fixture-run',
            'identity': 'fixture:work:1', 'revision': '2', 'resource': 'sm-workflow-work:retained-owner'},
            'response': request}
        files = [{'name': 'source', 'content': 'complete'}]
        supplied = A.review_package(detail, files, True, 'attested')
        packet = supplied['packet']
        self.assertEqual(packet['workResource'], 'sm-workflow-work:retained-owner')
        self.assertEqual(packet['checksReceipt'], 'run:validation:1')
        self.assertEqual(packet['review']['checks'][0]['exitCode'], 0)
        self.assertNotIn('stdout', packet['review']['checks'][0])
        self.assertEqual(packet['contract']['issues']['issues'][0]['evidence_reference'], 'run:old:1')
        self.assertEqual(packet['contract']['purposeRepair']['identity'], 'actual-contract')
        self.assertEqual(packet['contract']['selectedPlan']['effective_acceptance']['conditions'], ['required'])
        self.assertEqual(packet['contract']['issues']['issues'][0]['status'], 'OPEN')
        self.assertIn('RECURRING requires a unique 1-based findingOrdinal', A.REVIEW_RESULT_INSTRUCTIONS)
        self.assertIn('issueReport.deferredIssues', A.REVIEW_RESULT_INSTRUCTIONS)
        self.assertEqual(packet['contract']['instructions'], 'Evaluate all required conditions')
        state = A.prepare(detail, self.mapping, self.facts, ROOT, ROOT, supplied_review=supplied)
        self.assertEqual(A.restore(state, detail), state)
        detail['reference']['resource'] = 'sm-workflow-work:crossed-owner'
        with self.assertRaisesRegex(ValueError, 'differs'):
            A.restore(state, detail)
        del request['work']['issues']['issues'][0]['evidence_reference']
        with self.assertRaisesRegex(ValueError, 'retained evidence'):
            A.review_package(detail, files, True, 'attested')

    def test_supplied_review_declines_incomplete_or_oversized_without_truncation(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        request['work']['checks_receipt'] = 'fixture:validation:1'
        request['work']['candidate'] = {'head': 'head', 'tree': 'tree'}
        request['work']['review'] = {'diff': 'complete diff', 'checks': [{'identity': 'check'}]}
        files = [{'name': 'spec', 'content': 'x' * 65536}, {'name': 'source', 'content': '追加'}]
        packet = A.review_package(request, files, True, 'attested')
        self.assertEqual(packet['packet']['files'], files)
        self.assertGreater(packet['bytes'], 65536)
        self.assertEqual(A.review_package(request, files, False, 'attested')['reason'], 'completeness-unconfirmed')
        self.assertEqual(A.review_package(request, [], True, 'attested')['reason'], 'missing-or-ambiguous-supplied-files')
        self.assertEqual(A.review_package(request, files, True, 'attested', packet['bytes'] - 1)['reason'], 'package-too-large')
        with self.assertRaisesRegex(ValueError, '512 KiB'):
            A.review_package(request, files, True, 'attested', A.REVIEW_PACKAGE_MAX + 1)
        malformed = copy.deepcopy(request)
        malformed['issued_work_context']['execution_requirement'] = 'invalid'
        with self.assertRaisesRegex(ValueError, 'Malformed'):
            A.review_package(malformed, files, True, 'attested')
        self.assertEqual(A.prepare(request, self.mapping, self.facts, ROOT, ROOT)['status'], 'PREPARED')
        request['work']['kind'] = 'ImplementStep'
        with self.assertRaisesRegex(ValueError, 'issued review'):
            A.review_package(request, files, True, 'attested')

    def test_supplied_review_reproduces_ordered_multifile_package_and_provenance(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        request['work']['checks_receipt'] = 'fixture:validation:1'
        request['work']['candidate'] = {'head': 'candidate-head', 'tree': 'candidate-tree'}
        request['work']['review'] = {'diff': '+変更', 'checks': [{'identity': 'test'}]}
        files = [{'name': 'spec', 'content': '要件'}, {'name': 'source', 'content': 'code'}]

        first = A.review_package(request, files, True, 'caller-selected complete input')
        repeated = A.review_package(copy.deepcopy(request), copy.deepcopy(files), True,
                                    'caller-selected complete input')
        self.assertEqual(first, repeated)
        self.assertEqual(first['packet']['files'], files)
        self.assertEqual(first['packet']['candidate'], request['work']['candidate'])
        self.assertEqual(first['packet']['checksReceipt'], 'fixture:validation:1')
        self.assertEqual(first['packet']['workResource'], 'sm-workflow-work:actual')
        encoded = json.dumps(first['packet'], ensure_ascii=False, sort_keys=True,
                             separators=(',', ':')).encode('utf-8')
        self.assertEqual(first['bytes'], len(encoded))
        self.assertEqual(A.review_package(request, files, True, 'caller-selected complete input',
                                          len(encoded) - 1)['reason'], 'package-too-large')
        self.assertEqual(first['packet']['files'][0]['content'], '要件')

    def test_api_attempt_retains_identity_and_never_restarts_uncertain_execution(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['issued_work_context'].update(result_type='GoalPhaseWorkResult', run_id='actual-session')
        request['work']['checks_receipt'] = 'fixture:validation:1'
        request['work']['candidate'] = {'head': 'head', 'tree': 'tree'}
        request['work']['review'] = {'diff': 'diff', 'checks': [{'identity': 'check'}]}
        package = A.review_package(request, [{'name': 'spec', 'content': 'required'}], True, 'complete')
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'package.json'
            canonical = json.dumps(package['packet'], ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode('utf-8')
            path.write_bytes(canonical)
            state = A.api_prepare(request, package, 'sm-workflow-work:actual', 'attempt-1', str(path))
            self.assertEqual(state['arguments']['input']['packageResource'], path.as_uri())
            self.assertNotIn('packageJson', state['arguments']['input'])
            with self.assertRaisesRegex(ValueError, 'Actual work resource'):
                A.api_prepare(request, package, 'sm-workflow-work:crossed', 'attempt-1', str(path))
            path.write_bytes(b'{}')
            with self.assertRaisesRegex(ValueError, 'canonical'):
                A.api_prepare(request, package, 'sm-workflow-work:actual', 'attempt-1', str(path))
        started = A.api_started(state, state['arguments'], 'invocation-1')
        uncertain = A.api_uncertain(started, 'invocation-1', 'lost response')
        with self.assertRaises(ValueError):
            A.api_started(uncertain, state['arguments'], 'invocation-2')
        with self.assertRaises(ValueError):
            A.api_complete(uncertain, 'invocation-2', {})
        blocked_response = {'status': 'BLOCKED', 'attemptIdentity': 'attempt-1',
                            'continuationId': 'fixture:work:1', 'message': 'ai.input-budget'}
        blocked = A.api_complete(uncertain, 'invocation-1', blocked_response)
        self.assertEqual(blocked['status'], 'BLOCKED')
        self.assertEqual(blocked['response'], blocked_response)
        with self.assertRaises(ValueError):
            A.api_started(blocked, state['arguments'], 'invocation-2')
        with self.assertRaises(ValueError):
            A.api_complete(blocked, 'invocation-1', blocked_response)
        with self.assertRaises(ValueError):
            A.api_execution_evidence(blocked, [{'identity': 'receipt', 'revision': '1'}])
        opaque_block = dict(blocked_response, message='provider failed')
        with self.assertRaises(ValueError):
            A.api_complete(uncertain, 'invocation-1', opaque_block)
        for other_status in ('DECLINED', 'UNAVAILABLE', 'FAILED', 'UNCERTAIN'):
            other = A.api_complete(uncertain, 'invocation-1', dict(blocked_response, status=other_status))
            self.assertEqual(other['status'], 'UNCERTAIN' if other_status == 'UNCERTAIN' else 'RETURNED')
            self.assertEqual(other['response']['status'], other_status)
        crossed_block = copy.deepcopy(blocked_response)
        crossed_block['continuationId'] = 'another-continuation'
        with self.assertRaises(ValueError):
            A.api_complete(uncertain, 'invocation-1', crossed_block)
        response = {'status': 'COMPLETED', 'attemptIdentity': 'attempt-1',
                    'continuationId': 'fixture:work:1',
                    'result': {'outcome': 'decision-needed', 'summary': 'reviewed', 'findings': []}}
        returned = A.api_complete(uncertain, 'invocation-1', response)
        self.assertEqual(returned['status'], 'RETURNED')
        evidence = A.api_execution_evidence(returned, [{'identity': 'retained-result', 'revision': '1'}])
        self.assertEqual(evidence['execution']['executorContextIdentity'], 'invocation-1')
        self.assertNotIn('modelIdentity', evidence)
        crossed = copy.deepcopy(response)
        crossed['attemptIdentity'] = 'another-attempt'
        with self.assertRaises(ValueError):
            A.api_complete(uncertain, 'invocation-1', crossed)
        same_context = copy.deepcopy(returned)
        same_context['invocationIdentity'] = 'fixture-parent'
        with self.assertRaises(ValueError):
            A.api_execution_evidence(same_context, [{'identity': 'retained-result', 'revision': '1'}])

    def test_public_worker_result_projection_binds_format_type_and_context(self):
        request = copy.deepcopy(self.request)
        request['result_type'] = 'GoalPhaseWorkResult'
        request['retained_work'] = {'resource': 'sm-workflow-work:original'}
        request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
        state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        state = A.launched(state, state['launch'], {'task_name': 'fixture-worker'})
        public = {'outcome': 'completed', 'summary': 'full result', 'findings': [],
                  'dependencyValidation': {'binding': {'identity': 'source', 'revision': '1'},
                                           'approvals': [{'decision': {'identity': 'approval', 'revision': '2'}}]}}
        envelope = {'schemaVersion': A.PUBLIC_RETURN_SCHEMA, 'resultType': 'GoalPhaseWorkResult',
                    'workResource': request['retained_work']['resource'], 'result': public}
        compact = {'outcome': 'completed', 'summary': 'full result', 'resultType': 'GoalPhaseWorkResult',
                   'resultResource': 'file:///fixture/result.json'}
        self.assertEqual(A.complete(state, 'fixture-worker', compact)['semanticResult'], compact)
        returned = A.complete(state, 'fixture-worker', envelope)
        self.assertEqual(returned['semanticResult'], public)
        self.assertEqual(A.complete(state, 'fixture-worker', public)['semanticResult'], public)
        public['findings'].append('changed after return')
        self.assertEqual(returned['semanticResult']['findings'], [])
        invalid = []
        for key, replacement in [('schemaVersion', 'sm-workflow.goal-phase-native-work-result.v1'),
                                 ('resultType', 'GoalTaskWorkResult'), ('workResource', 'sm-workflow-work:other'), ('result', None)]:
            bad = copy.deepcopy(envelope); bad[key] = replacement; invalid.append(bad)
        invalid.extend([{**envelope, 'issuedWorkContext': request['issued_work_context']},
                        {k: v for k, v in {**envelope, 'issuedWorkContext': request['issued_work_context']}.items() if k != 'workResource'},
                        {**envelope, 'payload': public}, {**envelope, 'result_type': 'GoalPhaseWorkResult'},
                        {'payload': public}, {'outcome': 'completed', 'dependencyAdmission': None}])
        for bad in invalid:
            with self.subTest(value=bad), self.assertRaises(ValueError):
                A.complete(state, 'fixture-worker', bad)
        other = copy.deepcopy(state); other['request']['issued_work_context']['result_type'] = 'GoalTaskWorkResult'
        with self.assertRaises(ValueError):
            A.complete(other, 'fixture-worker', envelope)
        legacy = copy.deepcopy(self.request)
        with self.assertRaises(ValueError):
            A.project_result(legacy, envelope)
        # Both equal and unequal alias pairs are ambiguous at this projection boundary.
        for field in ('request_type', 'request_context', 'context_type'):
            for equal in (True, False):
                with self.subTest(field=field, equal=equal):
                    crossed = copy.deepcopy(request)
                    if field == 'request_type':
                        crossed['resultType'] = 'GoalPhaseWorkResult' if equal else 'GoalTaskWorkResult'
                    elif field == 'request_context':
                        crossed['issuedWorkContext'] = copy.deepcopy(crossed['issued_work_context']) if equal else {}
                    else:
                        crossed['issued_work_context']['resultType'] = 'GoalPhaseWorkResult' if equal else 'GoalTaskWorkResult'
                    with self.assertRaisesRegex(ValueError, 'Ambiguous projection field aliases'):
                        A.project_result(crossed, public)
                    with self.assertRaisesRegex(ValueError, 'Ambiguous projection field aliases'):
                        A.project_result(crossed, envelope)
        # Other pre-existing callers of alias retain their historical equal-alias behavior.
        self.assertEqual(A.alias({'resultType': 'same', 'result_type': 'same'}, 'resultType', 'result_type'), 'same')

    def test_bounded_roles_preserve_the_actual_request_context_and_observation(self):
        # Given the three bounded semantic names and the existing versioned policy.
        for kind, role in (('Implement', 'implementation'), ('Repair', 'repair'), ('Review', 'review'),
                           ('DeliveryAcceptance', 'implementation')):
            with self.subTest(kind=kind):
                request = copy.deepcopy(self.request)
                request['work']['kind'] = kind
                original = copy.deepcopy(request)
                # When the finite adapter binds a real tool return and semantic result.
                state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
                self.assertEqual(state['role'], role)
                self.assertEqual(state['contract'], tomllib.loads((ROOT / 'agents' / ('sm_workflow_' + role + '.toml'))
                                 .read_text())['developer_instructions'])
                worker = '/root/bounded-' + role
                state = A.launched(state, state['launch'], {'task_name': worker})
                result = {'outcome': 'accept' if kind in ('Review', 'DeliveryAcceptance') else 'completed', 'summary': 'Specification-owned return'}
                state = A.complete(state, worker, result)
                evidence = A.execution_evidence(state, [dict(identity='bounded-result', revision='1')])
                # Then public context, actual worker and logical candidate remain exact.
                self.assertEqual(state['request'], original)
                self.assertEqual(request, original)
                self.assertEqual(A.restore(state, original), state)
                self.assertEqual(evidence['workerIdentity'], worker)
                self.assertEqual(evidence['execution']['originContextIdentity'], 'fixture-parent')
                self.assertEqual(evidence['execution']['executorContextIdentity'], worker)
                self.assertEqual(evidence['execution']['profileIdentity'], 'mechanical')
                self.assertNotIn('modelIdentity', evidence)
        for unsupported in ('Inspect', 'Dispatch', 'Publish', 'implement'):
            request = copy.deepcopy(self.request)
            request['work']['kind'] = unsupported
            with self.assertRaisesRegex(ValueError, 'Unsupported semantic role'):
                A.prepare(request, self.mapping, self.facts, ROOT, ROOT)

    def test_delivery_launch_recovery_keeps_the_actual_arguments_and_unresolved_return(self):
        with tempfile.TemporaryDirectory() as directory:
            # Given an issued delivery judgment with two acceptance conditions.
            checkout = Path(directory)
            request, _ = self._codex_opportunity_request(checkout, False)
            work = request['work']
            work['kind'] = work['ai_opportunity']['work_kind'] = 'DeliveryAcceptance'
            work['state'] = {'input': {'conditions': ['checked', 'needs-source']}}
            prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout)
            # New preparation already supplies the read-only and unresolved-result directions.
            suffix = A.DELIVERY_READ_ONLY + A.DELIVERY_UNRESOLVED
            self.assertTrue(prepared['launch']['message'].endswith(suffix))
            prepared['launch']['message'] = prepared['launch']['message'].removesuffix(suffix)
            arguments = dict(prepared['launch'], message=prepared['launch']['message'] + A.DELIVERY_READ_ONLY)
            child = '/root/' + arguments['task_name']
            result = {'task_name': child}
            original = copy.deepcopy(prepared)
            # When the caller observes amended launch arguments.
            # Then only the known read-only appendix and original executor qualify.
            with self.assertRaisesRegex(ValueError, 'Actual launch arguments'):
                A.launched(prepared, arguments, result)
            for different in (dict(arguments, message=arguments['message'] + ' Also edit files.'),
                              dict(arguments, reasoning_effort='extra'),
                              dict(arguments, fork_turns='all')):
                with self.assertRaises(ValueError):
                    A.recover_delivery_launch(prepared, request, different, result)
            with self.assertRaises(ValueError):
                A.recover_delivery_launch(prepared, request, arguments, {'task_name': '/root/different'})
            crossed = copy.deepcopy(request)
            crossed['issued_work_context']['expected_revision'] = '3'
            with self.assertRaises(ValueError):
                A.recover_delivery_launch(prepared, crossed, arguments, result)

            started, _ = self._codex_transition_cli(checkout, 'recover_delivery_launch', state=prepared,
                request=request, arguments=arguments, result=result)
            self.assertEqual(prepared, original)
            self.assertEqual(started['launch'], prepared['launch'])
            self.assertEqual(started['actualLaunch'], arguments)
            self.assertEqual(started['launchReturn'], result)
            self.assertEqual(started['executorIdentity'], child)
            self.assertEqual(A.restore(started, request), started)
            with self.assertRaises(ValueError):
                A.recover_delivery_launch(started, request, arguments, result)
            with self.assertRaises(ValueError):
                A.resolve(started, self.facts)

            conditions = [dict(identity=identity, satisfied=True, detail='Scope of first assessment')
                          for identity in work['state']['input']['conditions']]
            raw = dict(outcome='accept', summary='Contradictory first assessment', findings=[],
                       conditions=conditions, unresolvedQuestions=['Original source was unavailable'])
            # When the original executor returns an accept with unresolved questions.
            returned, _ = self._codex_transition_cli(checkout, 'complete', state=started, agent_id=child,
                                                     semantic_result=raw)
            refs = [dict(identity='fixture-launch', revision='1'), dict(identity='fixture-first-assessment', revision='1')]
            # Then the first return is retained without eligibility for submission.
            with self.assertRaisesRegex(ValueError, 'unresolved questions'):
                A.execution_evidence(returned, refs)
            with self.assertRaises(ValueError):
                A.complete(returned, child, raw)
            invalid = dict(raw, outcome='decision-needed')
            with self.assertRaisesRegex(ValueError, 'unsettled condition'):
                A.clarify_delivery_result(returned, child, invalid)
            clarification = dict(invalid, conditions=[conditions[0],
                dict(conditions[1], satisfied=False, detail='Requires the original source')])
            with self.assertRaisesRegex(ValueError, 'original executor'):
                A.clarify_delivery_result(returned, '/root/different', clarification)
            with self.assertRaises(ValueError):
                A.clarify_delivery_result(returned, child,
                    dict(clarification, conditions=[dict(clarification['conditions'][1], identity='foreign')]))
            for bad in ({key: value for key, value in clarification.items() if key != 'summary'},
                        dict(clarification, summary='Line one\nLine two'),
                        dict(clarification, findings=[{'text': 'wrong type'}]),
                        dict(clarification, findings=['same', 'same']),
                        dict(clarification, fixAssessment={}), dict(clarification, diagnosticRepair={}),
                        dict(clarification, reviewDispositions=[])):
                with self.assertRaisesRegex(ValueError, 'valid DeliveryAcceptance'):
                    A.clarify_delivery_result(returned, child, bad)
            # When that executor supplies an eligible clarification.
            clarified, _ = self._codex_transition_cli(checkout, 'clarify_delivery_result', state=returned,
                                                      agent_id=child, semantic_result=clarification)
            # Then the clarification and raw return remain separate and attributable.
            self.assertEqual(A.restore(clarified, request), clarified)
            self.assertEqual(clarified['semanticResult'], raw)
            self.assertEqual(clarified['deliveryClarification'], clarification)
            self.assertNotIn('deliveryClarification', returned)
            self.assertEqual(A.execution_evidence(clarified, refs + [dict(identity='fixture-clarification',
                             revision='1')])['workerIdentity'], child)
            with self.assertRaises(ValueError):
                A.clarify_delivery_result(clarified, child, clarification)
            rows = [json.loads(line) for line in
                    (checkout / 'target/sm-workflow/logs/codex-ai-opportunities.jsonl').read_text().splitlines()]
            self.assertEqual([(row['event'], row['reason']) for row in rows],
                             [('launched', 'caller-launch-observed'), ('result', 'returned')])

    def test_all_edges_and_exhaustion_preserve_exact_effort(self):
        # Given each configured route and progressively unavailable prefixes.
        for role in self.mapping['assignments']:
            path, current = [], role
            while current:
                path.append(current)
                current = self.mapping['edges'].get(current)
            request = copy.deepcopy(self.request)
            request['work']['operating_profile']['dispatch'].update(role=role, candidates=path)
            for unavailable in range(len(path) + 1):
                facts = copy.deepcopy(self.facts)
                for candidate in path[:unavailable]:
                    concrete = self.mapping['assignments'][candidate]
                    for fact in facts:
                        if all(fact[k] == concrete[k] for k in ('model', 'effort')):
                            fact['availability'] = 'unavailable'
                state = A.prepare(request, self.mapping, facts, ROOT, ROOT)
                self.assertEqual(len(state['attempts']), unavailable)
                decision = state['routeSelection']
                self.assertEqual(decision['route'], 'codex')
                self.assertEqual(decision['continuation'], request['issued_work_context']['continuation_id'])
                if unavailable == len(path):
                    self.assertEqual(decision['disposition'], 'excluded')
                    self.assertEqual(state['status'], 'UNAVAILABLE')
                else:
                    self.assertEqual(decision['disposition'], 'selected')
                    concrete = self.mapping['assignments'][path[unavailable]]
                    self.assertEqual(state['launch']['model'], concrete['model'])
                    self.assertEqual(state['launch']['reasoning_effort'], concrete['effort'])

    def test_captured_subset_is_executed_without_restoring_removed_edges(self):
        request = copy.deepcopy(self.request)
        request['work']['operating_profile']['dispatch'].update(
            edges={'mechanical': 'small'}, candidates=['mechanical', 'small'])
        facts = copy.deepcopy(self.facts)
        facts[0]['availability'] = 'unavailable'
        state = A.prepare(request, self.mapping, facts, ROOT, ROOT)
        self.assertEqual(state['resolved']['candidate'], 'small')
        self.assertEqual(A.launched(state, state['launch'], {'task_name': '/root/subset'})['executorIdentity'], '/root/subset')
        for fact in facts:
            if fact['model'] == 'gpt-6.1-terra' and fact['effort'] == 'medium':
                fact['availability'] = 'unavailable'
        exhausted = A.prepare(request, self.mapping, facts, ROOT, ROOT)
        self.assertEqual(exhausted['status'], 'UNAVAILABLE')
        self.assertEqual([a['candidate'] for a in exhausted['attempts']], ['mechanical', 'small'])
        request['work']['operating_profile']['dispatch']['edges'] = {'mechanical': 'hardest'}
        with self.assertRaises(ValueError):
            A.prepare(request, self.mapping, facts, ROOT, ROOT)

    def test_public_role_key_aliases_preserve_request_subset_and_reject_collisions(self):
        for key in ('sol_medium', 'solMedium'):
            request = copy.deepcopy(self.request)
            policy = request['work']['operating_profile']['dispatch']
            policy.update(role='sol-medium', candidates=['sol-medium', 'difficult'],
                          edges={key: 'difficult'})
            original = copy.deepcopy(request)
            facts = copy.deepcopy(self.facts)
            for fact in facts:
                if fact['model'] == 'gpt-6.1-sol' and fact['effort'] == 'medium':
                    fact['availability'] = 'unavailable'
            state = A.prepare(request, self.mapping, facts, ROOT, ROOT)
            self.assertEqual(state['resolved']['candidate'], 'difficult')
            self.assertEqual(state['policy'], policy)
            self.assertEqual(state['request'], original)
            self.assertEqual(request, original)

            self.assertEqual(A.restore(state, request), state)
            for target in ('difficult', 'hardest'):
                policy['edges']['sol-medium'] = target
                with self.assertRaisesRegex(ValueError, 'logical role key aliases'):
                    A.prepare(request, self.mapping, facts, ROOT, ROOT)

    def test_real_tool_task_name_is_retained_and_crossed_aliases_are_refused(self):
        prepared = self.prepare()
        returned = {'task_name': '/root/actual-supported-shape'}
        state = A.launched(prepared, prepared['launch'], returned)
        self.assertEqual(state['launchReturn'], returned)
        state = A.complete(state, returned['task_name'], {'outcome': 'accept', 'summary': 'Fixture', 'findings': []})
        evidence = A.execution_evidence(state, [dict(identity='fixture-result', revision='1')])
        self.assertEqual(evidence['workerIdentity'], returned['task_name'])
        self.assertNotIn('modelIdentity', evidence)
        with self.assertRaises(ValueError):
            A.launched(prepared, prepared['launch'], dict(returned, agent_id='/root/other'))

    def test_assignment_names_distinguish_continuations_and_remain_stable_on_resume(self):
        # Given repeated repairs/reviews of the same role in one caller context.
        first = self.prepare()
        next_request = copy.deepcopy(self.request)
        next_request['issued_work_context']['continuation_id'] = 'fixture:work:2'
        second = A.prepare(next_request, self.mapping, self.facts, ROOT, ROOT)
        self.assertRegex(first['launch']['task_name'], r'^sm_review_[0-9a-f]{12}$')
        self.assertNotEqual(first['launch']['task_name'], second['launch']['task_name'])
        self.assertEqual(self.prepare()['launch'], first['launch'])
        self.assertEqual(A.restore(json.loads(json.dumps(first)), self.request), first)
        # A caller name collision is not model unavailability or a successful start.
        stopped = A.rejected(first, first['launch'], dict(
            kind='task-name-conflict', executionStarted=False, source='fixture-tool-rejection'), self.facts)
        self.assertEqual(stopped['status'], 'STOPPED')
        self.assertEqual(stopped['attempts'], [])
        # Existing saved launches and the actual tool-returned identity stay exact.
        legacy = copy.deepcopy(first)
        legacy['launch']['task_name'] = 'sm_review'
        self.assertEqual(A.restore(legacy, self.request), legacy)
        returned = {'task_name': '/root/' + first['launch']['task_name']}
        started = A.launched(first, first['launch'], returned)
        self.assertEqual(A.restore(started, self.request)['launchReturn'], returned)
        self.assertEqual(started['executorIdentity'], returned['task_name'])

    def test_large_public_request_uses_verified_artifact_without_copying_logs_into_launch(self):
        request = copy.deepcopy(self.request)
        request['work']['diagnostic_history'] = ['large fixture evidence ' * 20000]
        with self.assertRaises(ValueError):
            A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        with tempfile.TemporaryDirectory() as directory:
            artifact = Path(directory) / 'public-request.json'
            artifact.write_text(json.dumps(request))
            state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT, str(artifact))
            self.assertEqual(state['request'], request)
            self.assertIn(str(artifact), state['launch']['message'])
            self.assertNotIn('large fixture evidence', state['launch']['message'])
            self.assertLess(len(state['launch']['message']), 32768)
            self.assertEqual(A.restore(state, request), state)
            artifact.write_text(json.dumps(self.request))
            with self.assertRaises(ValueError):
                A.prepare(request, self.mapping, self.facts, ROOT, ROOT, str(artifact))

    def test_actual_generated_payload_installs_adapter_and_exact_mapping(self):
        # Given the current build's real generated component resources, supplied
        # by the owning selected Scala suite rather than a fabricated inventory.
        resource_root = Path(os.environ['SM_WORKFLOW_GENERATED_RESOURCES'])
        spec = importlib.util.spec_from_file_location('generated_installer', resource_root / 'install-sm-workflow.py')
        installer = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(installer)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            archive = root / 'product.zip'
            installer.package_bundle(resource_root, archive)
            payload = installer.load_bundle(archive)
            installed = root / 'shared'
            installer.install(payload, installed, root / 'home', write=True)
            self.assertEqual((installed / 'scripts/goal-phase-dispatch.py').read_bytes(),
                             (resource_root / 'scripts/goal-phase-dispatch.py').read_bytes())
            mapped = json.loads((installed / 'skills/sm-goal-phase/dispatch-mappings.json').read_text())
            adapter_spec = importlib.util.spec_from_file_location('installed_adapter', installed / 'scripts/goal-phase-dispatch.py')
            adapter = importlib.util.module_from_spec(adapter_spec)
            adapter_spec.loader.exec_module(adapter)
            request = copy.deepcopy(self.request)
            request['work'] = json.loads(os.environ['SM_WORKFLOW_PUBLIC_DISPATCH_WORK'])
            self.assertIn('sol_medium', request['work']['operating_profile']['dispatch']['edges'])
            original = copy.deepcopy(request)
            state = adapter.prepare(request, mapped, self.facts, installed, ROOT)
            self.assertIn('read-only', state['launch']['message'])
            self.assertEqual(state['request'], original)
            self.assertEqual(request, original)

            # The installed resource also assembles the issued candidate, rather
            # than reading the possibly dirty source worktree.
            head = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD'], text=True).strip()
            tree = subprocess.check_output(['git', '-C', str(ROOT), 'rev-parse', 'HEAD^{tree}'], text=True).strip()
            path = 'scripts/goal-phase-dispatch.py'
            candidate_content = subprocess.check_output(['git', '-C', str(ROOT), 'show', head + ':' + path]).decode('utf-8')
            request['result_type'] = request['issued_work_context']['result_type'] = 'GoalPhaseWorkResult'
            request['work'].update(candidate={'head': head, 'tree': tree}, checks_receipt='fixture:receipt',
                                   review={'diff': 'fixture diff', 'checks': [{'identity': 'test'}]})
            first = adapter.assemble_review_package(request, ROOT, [path], [], True, 'fixture scope')
            repeated = adapter.assemble_review_package(request, ROOT, [path], [], True, 'fixture scope')
            self.assertEqual(first, repeated)
            self.assertEqual(first['status'], 'READY')
            self.assertEqual(first['suppliedReview']['packet']['files'], [{'name': path, 'content': candidate_content}])
            self.assertEqual(first['provenance']['candidate'], {'head': head, 'tree': tree})
            self.assertEqual(adapter.assemble_review_package(request, ROOT, ['missing-fixture'], [], True,
                                                              'fixture scope')['reason'], 'candidate-file-unavailable')

    def test_launch_callback_preserves_role_contract_arguments_return_and_resume(self):
        # Given exposed absence of Luna/Terra, then an available Sol high.
        facts = copy.deepcopy(self.facts)
        for fact in facts:
            if fact['model'] != 'gpt-6.1-sol' or fact['effort'] != 'high':
                fact['availability'] = 'unavailable'
        calls = []
        def launch(**args):
            calls.append(args)
            return {'agent_id': 'fixture-agent', 'status': 'running'}
        state = A.dispatch(self.request, self.mapping, facts, launch, ROOT, ROOT)
        self.assertEqual(len(calls), 1)
        self.assertEqual(calls[0]['model'], 'gpt-6.1-sol')
        self.assertEqual(calls[0]['reasoning_effort'], 'high')
        self.assertEqual(calls[0]['fork_turns'], 'none')
        self.assertIn('read-only', calls[0]['message'])
        self.assertEqual(state['observed'], None)
        state = A.complete(state, 'fixture-agent', {'outcome': 'decision-needed', 'summary': 'Fixture', 'findings': []})
        self.assertEqual(state['status'], 'RETURNED')
        evidence = A.execution_evidence(state, [dict(identity='fixture-result', revision='1')])
        self.assertEqual(evidence['execution']['executorContextIdentity'], 'fixture-agent')
        self.assertEqual(evidence['execution']['profileIdentity'], 'difficult')
        self.assertNotIn('modelIdentity', evidence)
        self.assertEqual(A.restore(json.loads(json.dumps(state)), self.request), state)
        with self.assertRaises(ValueError):
            A.resolve(state, self.facts)
        with self.assertRaises(ValueError):
            A.complete(state, 'other', {'outcome': 'completed'})

    def test_owner_task_specification_binds_exact_executor_and_never_switches_model(self):
        request = copy.deepcopy(self.request)
        request.update(result_type='GoalPhaseWorkResult', session_id='fixture-session')
        request['issued_work_context']['run_id'] = 'fixture-session'
        request['work'].update(kind='ImplementStep', candidate={'head': 'head', 'tree': 'tree'},
            step_identity='S1', selected_plan={'steps': [{'identity': 'S1', 'checks': ['compile', 'admission']}]})
        request['issued_work_context']['execution_requirement'].update(review_required=False,
            disposition={'placement': 'DELEGATED', 'independence': 'OPTIONAL', 'origin_context_identity': 'parent'})
        directive = {'identity': 'directive', 'version': '1', 'provenance': 'original-source',
            'applicability': {'diagnostic': 'diagnostic', 'semanticContext': 'scala', 'projectPolicy': 'policy',
                              'toolVersion': '3', 'evidence': ['diagnostic']},
            'reviewViewpoints': ['review'], 'executionInstructions': ['make bounded edit'], 'repairStrategy': 'repair',
            'decomposition': ['one'], 'requiredContext': ['diagnostic'], 'expectedOutputs': ['result'],
            'validationConditions': ['compile'], 'requiredCapabilities': ['coding']}
        spec = {'candidate': {'head': 'head', 'tree': 'tree'}, 'directive': directive, 'origin': 'template',
                'selectedModel': None, 'entitlement': None, 'uncertainty': [], 'applicabilityEvidence': ['diagnostic'],
                'mandatoryValidation': ['compile', 'admission'],
                'executor': {'model': 'gpt-6.1-terra', 'family': 'Terra', 'reference': 'owner-route'}}
        request['issued_work_context']['context'] = {'taskSpecification': spec}
        state = A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        self.assertEqual(state['resolved']['candidate'], 'small')
        self.assertEqual(state['attempts'], [])
        self.assertEqual(state['launch']['model'], 'gpt-6.1-terra')
        self.assertIn(json.dumps(spec, ensure_ascii=False, sort_keys=True, separators=(',', ':')), state['launch']['message'])
        self.assertEqual(A.restore(state, request), state)
        larger = copy.deepcopy(request)
        larger_spec = larger['issued_work_context']['context']['taskSpecification']
        larger_spec['directive']['executionInstructions'] = [
            f'{index}: ' + '修' * 1400 for index in range(32)
        ]
        larger_state = A.prepare(larger, self.mapping, self.facts, ROOT, ROOT)
        self.assertEqual(larger_state['taskSpecification'], larger_spec)
        self.assertEqual(A.restore(larger_state, larger), larger_state)
        rejection = {'kind': 'model-effort-unavailable', 'executionStarted': False, 'source': 'fixture'}
        rejected = A.rejected(state, state['launch'], rejection, self.facts)
        self.assertEqual(rejected['status'], 'UNAVAILABLE')
        self.assertEqual([x['candidate'] for x in rejected['attempts']], ['small'])
        self.assertEqual(A.restore(rejected, request), rejected)
        unavailable = copy.deepcopy(self.facts)
        for fact in unavailable:
            if fact['model'] == 'gpt-6.1-terra' and fact['effort'] == 'medium':
                fact['availability'] = 'unavailable'
        self.assertEqual(A.prepare(request, self.mapping, unavailable, ROOT, ROOT)['status'], 'UNAVAILABLE')
        repair = copy.deepcopy(request)
        repair['work']['kind'] = 'RepairStep'
        repair['work'].pop('candidate')
        repair['work']['check_failure'] = {'validation': {'scope_identity': 'S1',
            'candidate': {'head': 'head', 'tree': 'tree'}, 'outcome': 'repair-required'}}
        self.assertEqual(A.prepare(repair, self.mapping, self.facts, ROOT, ROOT)['launch']['model'], 'gpt-6.1-terra')
        for field in ('scope_identity', 'candidate'):
            crossed = copy.deepcopy(repair)
            crossed['work']['check_failure']['validation'][field] = 'other' if field == 'scope_identity' else {'head': 'old', 'tree': 'tree'}
            with self.assertRaises(ValueError, msg=field):
                A.prepare(crossed, self.mapping, self.facts, ROOT, ROOT)
        direct = copy.deepcopy(repair)
        direct['work']['candidate'] = {'head': 'head', 'tree': 'tree'}
        direct['work']['check_failure']['validation']['candidate'] = {'head': 'old', 'tree': 'tree'}
        self.assertEqual(A.prepare(direct, self.mapping, self.facts, ROOT, ROOT)['launch']['model'], 'gpt-6.1-terra')
        direct['work']['candidate'] = {'head': 'wrong', 'tree': 'tree'}
        with self.assertRaises(ValueError):
            A.prepare(direct, self.mapping, self.facts, ROOT, ROOT)
        sol = copy.deepcopy(request)
        sol['issued_work_context']['context']['taskSpecification']['executor'] = {
            'model': 'gpt-6.1-sol', 'family': 'Sol', 'reference': 'owner-sol'}
        selected = A.prepare(sol, self.mapping, self.facts, ROOT, ROOT)
        self.assertEqual(selected['resolved']['candidate'], 'sol-medium')
        self.assertEqual(selected['launch']['model'], 'gpt-6.1-sol')
        self.assertEqual(selected['attempts'], [])
        observation = A.caller_route_observation(selected)['state']
        self.assertEqual(observation['policy']['candidates'], ['sol-medium', 'difficult', 'hardest'])
        self.assertEqual(observation['resolved']['candidate'], observation['policy']['candidates'][0])
        self.assertEqual(selected['policy']['candidates'], self.request['work']['operating_profile']['dispatch']['candidates'])
        excluded = A.caller_route_observation(rejected)['state']
        self.assertEqual(excluded['policy']['candidates'], ['small'])
        self.assertEqual([attempt['candidate'] for attempt in excluded['attempts']], ['small'])
        tampered = copy.deepcopy(state)
        tampered['taskSpecification']['directive']['provenance'] = 'other'
        with self.assertRaises(ValueError):
            A.restore(tampered, request)
        tampered = copy.deepcopy(state)
        tampered['launch']['message'] = 'different'
        with self.assertRaises(ValueError):
            A.restore(tampered, request)
        for mutation in ('candidate', 'checks', 'unbound', 'instructions', 'unknown-model'):
            invalid = copy.deepcopy(request)
            value = invalid['issued_work_context']['context']['taskSpecification']
            if mutation == 'candidate': value['candidate']['tree'] = 'other'
            if mutation == 'checks': value['mandatoryValidation'] = ['admission', 'compile']
            if mutation == 'unbound': value['executor'] = None
            if mutation == 'instructions': value['directive']['executionInstructions'] = ['']
            if mutation == 'unknown-model': value['executor']['model'] = 'gpt-6-terra'
            with self.assertRaises(ValueError, msg=mutation):
                A.prepare(invalid, self.mapping, self.facts, ROOT, ROOT)

    def test_claimed_handoff_preserves_strategy_and_refuses_crossed_launch(self):
        request = copy.deepcopy(self.request)
        request['session_id'] = 'session'
        request['issued_work_context']['run_id'] = 'session'
        request['work'].update(step_identity='S', candidate={'head': 'h', 'tree': 't'},
            selected_plan={'identity': 'plan', 'revision': 'v1',
                           'steps': [{'identity': 'S', 'checks': ['compile', 'test-admission']}]})
        application = {'schema': 'sm-workflow.strategy-application.v1', 'session': 'session',
            'planIdentity': 'plan', 'planRevision': 'v1', 'workKind': 'ReviewStep', 'step': 'S',
            'generation': 1, 'candidate': {'head': 'h', 'tree': 't'}, 'phaseReference': 'phase',
            'stepReferences': ['step'], 'mandatoryChecks': ['compile', 'test-admission'],
            'instructions': [{'identity': 'phase', 'text': 'phase instructions'},
                             {'identity': 'step', 'text': 'step instructions'},
                             {'identity': 'strategy-safeguards', 'text': 'safeguards'}], 'digest': ''}
        application['digest'] = hashlib.sha256(json.dumps(application, ensure_ascii=False, sort_keys=True,
            separators=(',', ':')).encode()).hexdigest()
        request['issued_work_context']['context'] = {'strategy_context': {'session': 'session',
            'generation': 1, 'application': application}}
        with tempfile.TemporaryDirectory() as directory:
            checkout = (Path(directory) / 'checkout').resolve()
            checkout.mkdir()
            subprocess.run(['git', 'init', '-q', str(checkout)], check=True)
            artifact = (Path(directory) / 'request.json').resolve()
            artifact.write_text(json.dumps(request), encoding='utf-8')
            prepared = A.prepare(request, self.mapping, self.facts, ROOT, checkout, str(artifact))
            full = prepared['launch']['message']
            claimed = A.claim_launch(prepared, request)
            self.assertEqual(Path(claimed['launchHandoff']['path']).read_text(), full)
            self.assertIn(json.dumps(application, ensure_ascii=False, sort_keys=True,
                                     separators=(',', ':')), full)
            self.assertIn('This is read-only work. Do not edit files.', claimed['launch']['message'])
            self.assertEqual(A.restore(claimed, request), claimed)
            with self.assertRaises(ValueError):
                A.claim_launch(prepared, request)
            for changed in (dict(claimed['launch'], message=claimed['launch']['message'].replace(
                                ' This is read-only work. Do not edit files.', '')),
                            dict(claimed['launch'], task_name='crossed')):
                with self.assertRaises(ValueError):
                    A.launched(claimed, changed, {'task_name': '/root/' + changed['task_name']})
            with self.assertRaises(ValueError):
                A.launched(claimed, claimed['launch'], {'task_name': '/root/crossed'})
            started = A.launched(claimed, claimed['launch'], {'task_name': '/root/' + claimed['launch']['task_name']})
            self.assertEqual(A.restore(started, request), started)
            self.assertEqual(A.restore(prepared, request), prepared)

    def test_nonavailability_failures_and_unknown_capability_never_fallback(self):
        state = self.prepare()
        for kind in ('permission', 'policy', 'invalid-config', 'timeout', 'transport', 'declined', 'execution-failed'):
            result = A.rejected(state, state['launch'], dict(kind=kind, executionStarted=False, source='fixture'), self.facts)
            self.assertEqual(result['status'], 'STOPPED')
            self.assertEqual(result['attempts'], [])
        result = A.rejected(state, state['launch'], dict(kind='model-effort-unavailable', executionStarted=True, source='fixture'), self.facts)
        self.assertEqual(result['status'], 'STOPPED')
        self.assertEqual(self.prepare([])['status'], 'CAPABILITY_UNKNOWN')
        rejection = dict(kind='model-effort-unavailable', executionStarted=False, source='fixture-typed-rejection')
        result = A.rejected(state, state['launch'], rejection, self.facts)
        self.assertEqual(result['resolved']['candidate'], 'small')
        self.assertEqual(len(result['attempts']), 1)
        with self.assertRaises(ValueError):
            A.launched(state, dict(state['launch'], reasoning_effort='low'), {'agent_id': 'fixture'})

    def test_no_retrospective_or_crossed_capture_and_no_inline_independent_review(self):
        request = copy.deepcopy(self.request)
        del request['work']['operating_profile']
        with self.assertRaises(ValueError):
            A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        request = copy.deepcopy(self.request)
        request['work']['operating_profile']['dispatch'].update(placement='INLINE', role='parent', candidates=['parent'])
        request['issued_work_context']['execution_requirement']['disposition']['placement'] = 'INLINE'
        with self.assertRaises(ValueError):
            A.prepare(request, self.mapping, self.facts, ROOT, ROOT)
        request['issued_work_context']['execution_requirement']['review_required'] = False
        request['issued_work_context']['execution_requirement']['disposition']['independence'] = 'OPTIONAL'
        self.assertEqual(A.prepare(request, self.mapping, [], ROOT, ROOT)['status'], 'INLINE')
        state = self.prepare()
        crossed = copy.deepcopy(self.request)
        crossed['issued_work_context']['expected_revision'] = '3'
        with self.assertRaises(ValueError):
            A.restore(state, crossed)
        malformed = copy.deepcopy(self.mapping)
        malformed['assignments']['hardest']['effort'] = None
        with self.assertRaises(ValueError):
            A.prepare(self.request, malformed, self.facts, ROOT, ROOT)


if __name__ == '__main__':
    unittest.main()
