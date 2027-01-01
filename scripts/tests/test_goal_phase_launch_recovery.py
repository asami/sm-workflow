import copy
import json
import runpy
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


SCRIPTS = Path(__file__).resolve().parents[1]
adapter = runpy.run_path(str(SCRIPTS / "goal-phase-dispatch.py"))


class InterruptedDesignHandoffTest(unittest.TestCase):
    def setUp(self):
        issued = dict(run_id="session", continuation_id="implementation", expected_revision="7")
        request = dict(work=dict(kind="ImplementStep"), issued_work_context=issued)
        self.state = dict(repository="/repo", request=request, role="implementation", attempts=[])
        self.full = dict(task_name="worker", message="implement", model="model")
        path = adapter["_launch_handoff_path"](self.state)
        design = Path("/repo/target/sm-workflow") / ("phase-design-handoff-" + "a" * 64 + ".txt")
        arguments = adapter["_handoff_arguments"]
        turn = dict(id="turn", status="interrupted")
        read = dict(type="commandExecution", command=f"/bin/zsh -lc 'cat {design}'",
                    status="completed", exitCode=0)
        record = dict(session="session", continuationId="implementation", revision="7",
                      claimStatus="PREPARED", nativeSubmission="none", knownPreviouslyDirty=True,
                      worktreeStatus=" M Owned.scala\n", actualLaunchReturn=dict(task_name="/root/worker"),
                      expectedArguments=arguments(self.state, path, self.full),
                      actualArguments=arguments(self.state, design, self.full),
                      agentObservation=dict(agent="/root/worker", child="child", turns=[turn]))
        transcript = dict(thread=dict(id="child", status=dict(type="idle")), page=dict(hasMore=False),
                          turns=[dict(turn, items=[dict(type="reasoning"), read])])
        self.stop = dict(schemaVersion=adapter["MISDIRECTED_LAUNCH_SCHEMA"],
                         record=record, transcript=transcript)

    def identity(self, stop):
        return adapter["_interrupted_launch_identity"](self.state, self.full, dict(stop=stop))

    def test_only_the_confirmed_read_of_the_wrong_handoff_is_recoverable(self):
        self.assertEqual(self.identity(self.stop), "/root/worker")
        for key, value in (("revision", "8"), ("nativeSubmission", "submitted"),
                           ("knownPreviouslyDirty", False)):
            stop = copy.deepcopy(self.stop)
            stop["record"][key] = value
            with self.assertRaises(ValueError):
                self.identity(stop)


    def test_incomplete_history_or_another_effect_prevents_retry(self):
        for change in ("partial", "partial-turn", "another-command", "different-child", "live"):
            stop = copy.deepcopy(self.stop)
            history = stop["transcript"]
            if change == "partial":
                history["page"]["hasMore"] = True
            elif change == "partial-turn":
                history["turns"][0]["nextItemCursor"] = "more-items"
            elif change == "another-command":
                history["turns"][0]["items"].append(dict(type="fileChange"))
            elif change == "different-child":
                history["thread"]["id"] = "other"
            else:
                history["thread"]["status"]["type"] = "active"
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.identity(stop)


class UnstartedReviewHandoffTest(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        root = self.root = Path(workspace.name).resolve()
        self.git('init', '-q')
        self.git('config', 'user.name', 'Reviewer Fixture')
        self.git('config', 'user.email', 'fixture@example.invalid')
        (root / '.gitignore').write_text('target/\n')
        self.source = root / 'Candidate.scala'
        self.source.write_text('base\n')
        self.git('add', '.')
        self.git('commit', '-qm', 'base')
        original_head = self.git('rev-parse', 'HEAD').strip()
        self.source.write_text('accepted predecessor\n')
        self.git('add', self.source.name)
        self.git('commit', '-qm', 'accepted predecessor')
        candidate_head = self.git('rev-parse', 'HEAD').strip()
        self.source.write_text('candidate\n')
        self.git('add', self.source.name)
        issued = dict(run_id='session', continuation_id='review', expected_revision='7')
        candidate_tree = self.git('write-tree').strip()
        work = dict(kind='ReviewStep', originalBase=dict(head=original_head),
                    candidate=dict(head=candidate_head, tree=candidate_tree))
        self.state = dict(repository=str(root), request=dict(work=work, issued_work_context=issued),
                          role='review', attempts=[], status='PREPARED',
                          pinnedWork=dict(baseCommit=original_head, candidateTree=candidate_tree))
        full = self.full = dict(task_name='reviewer', message='exact review instructions', model='model')
        adapter['_save_launch_handoff'](self.state, full, None)
        self.wrong = str(root / 'target/sm-workflow/tasks/old/../missing')
        actual = dict(self.state['launch'], message=adapter['HANDOFF_PREFIX'] + f'"{self.wrong}".')
        read = dict(type='commandExecution', command=f"""/bin/zsh -lc "cat '{self.wrong}'" """.strip(),
                    cwd=str(root), status='failed', exitCode=1,
                    output=dict(text=f'cat: {self.wrong}: No such file or directory\n', truncated=False))
        turn = dict(id='turn', status='completed')
        record = dict(session='session', continuationId='review', revision='7', claimStatus='PREPARED',
                      nativeSubmission='none', actualLaunchReturn=dict(task_name='/root/reviewer'),
                      expectedArguments=copy.deepcopy(self.state['launch']), actualArguments=actual,
                      agentObservation=dict(agent='/root/reviewer', child='child', parent='parent', turns=[turn]))
        transcript = dict(thread=dict(id='child', status=dict(type='idle')), page=dict(hasMore=False),
                          turns=[dict(turn, items=[read, dict(type='subAgentActivity', kind='interacted',
                                                            agentThreadId='parent', agentPath='/root'),
                                                   dict(type='agentMessage', phase='final_answer')])])
        self.stop = dict(schemaVersion=adapter['REVIEW_NONSTART_SCHEMA'], record=record, transcript=transcript)

    def git(self, *arguments):
        return subprocess.run(['git', *arguments], cwd=self.root, capture_output=True, check=True, text=True).stdout

    def recover(self, state):
        retry = adapter['retry_interrupted_launch']
        with patch.dict(retry.__globals__, _launch_claim_source=lambda state, request: copy.deepcopy(state),
                        _match_prepared_launch=lambda state, full: None):
            return retry(state, dict(availability='available'), self.stop)

    def test_reuses_exact_read_only_instructions_once_on_the_staged_candidate(self):
        recovered = self.recover(self.state)
        self.assertEqual(recovered['launch']['task_name'], 'reviewer_retry_2')
        self.assertTrue(recovered['launch']['message'].endswith(adapter['HANDOFF_READ_ONLY']))
        self.assertEqual(Path(recovered['launchHandoff']['path']).read_text(), self.full['message'])
        self.assertEqual(adapter['_retained_launch_handoff'](recovered), self.full)
        with self.assertRaisesRegex(ValueError, 'already exists'):
            self.recover(self.state)
        with self.assertRaisesRegex(ValueError, 'pending claim'):
            self.recover(recovered)

    def test_refuses_a_different_issued_candidate_head(self):
        work = self.state['request']['work']
        work['candidate']['head'] = work['originalBase']['head']
        with self.assertRaisesRegex(ValueError, 'pinned staged candidate'):
            self.recover(self.state)

    def test_refuses_working_file_and_index_changes(self):
        self.source.write_text('unexpected\n')
        with self.assertRaisesRegex(ValueError, 'Candidate index or working files changed'):
            self.recover(self.state)
        self.git('add', self.source.name)
        with self.assertRaisesRegex(ValueError, 'Candidate index or working files changed'):
            self.recover(self.state)

    def test_refuses_changed_handoff_or_untracked_work(self):
        Path(self.state['launchHandoff']['path']).write_text('different instructions')
        with self.assertRaisesRegex(ValueError, 'exact private instructions'):
            self.recover(self.state)
        Path(self.state['launchHandoff']['path']).write_text(self.full['message'])
        (self.root / 'untracked').touch()
        with self.assertRaisesRegex(ValueError, 'pinned staged candidate'):
            self.recover(self.state)

    def test_refuses_incomplete_active_or_effectful_observation(self):
        for change in ('partial', 'active', 'other-action', 'successful-read', 'truncated', 'submitted',
                       'wrong-revision', 'extra-launch-option', 'different-path', 'other-notice'):
            with self.subTest(change=change):
                stop = copy.deepcopy(self.stop)
                history = stop['transcript']
                items = history['turns'][0]['items']
                if change == 'partial':
                    history['page']['hasMore'] = True
                elif change == 'active':
                    history['thread']['status']['type'] = 'active'
                elif change == 'other-action':
                    items.insert(1, dict(type='commandExecution'))
                elif change == 'successful-read':
                    items[0].update(status='completed', exitCode=0)
                elif change == 'truncated':
                    items[0]['output']['truncated'] = True
                elif change == 'submitted':
                    stop['record']['nativeSubmission'] = 'submitted'
                elif change == 'wrong-revision':
                    stop['record']['revision'] = '8'
                elif change == 'extra-launch-option':
                    stop['record']['actualArguments']['model'] = 'other'
                elif change == 'different-path':
                    items[0]['command'] = items[0]['command'].replace('missing', 'other')
                elif change == 'other-notice':
                    items[1]['agentThreadId'] = 'other'
                with self.assertRaises(ValueError):
                    adapter['_interrupted_launch_identity'](self.state, self.full, dict(stop=stop))

    def test_repair_should_use_the_reviewed_step_candidate_after_only_assignment_reads(self):
        # Given a staged candidate with an issued repair for its prior Step review.
        state = copy.deepcopy(self.state)
        issued = state['request']['issued_work_context']
        issued.update(continuation_id='repair', execution_requirement={
            'disposition': {'origin_context_identity': 'parent'}})
        work = state['request']['work']
        work.update(kind='RepairStep', step_identity='step', review={'prior_reviews': [
            dict(kind='ReviewStep', step='step', candidate=work['candidate'], result={'outcome': 'repair'})]})
        artifact = self.root / 'target' / 'request.json'
        artifact.write_text('retained Request')
        state.update(role='repair', requestArtifact=str(artifact))
        full = dict(task_name='repairer', message='exact repair instructions', model='model')
        adapter['_save_launch_handoff'](state, full, None)
        launch = state['launch']
        actions = [dict(type='commandExecution', command=f'''/bin/zsh -lc "cat '{path}'"''',
                        cwd=str(self.root), status='completed', exitCode=0)
                   for path in (state['launchHandoff']['path'], artifact)]
        record = dict(session='session', continuationId='repair', revision='7', claimStatus='PREPARED',
                      nativeSubmission='none', actualLaunchReturn={'task_name': '/root/repairer'},
                      expectedArguments=launch, actualArguments=dict(launch, message=launch['message'] + ' Trailing text.'),
                      child='child', turn='turn', parent='parent')
        turn = dict(id='turn', status='completed', items=actions + [dict(type='agentMessage', phase='final_answer')])
        transcript = dict(thread=dict(id='child', status={'type': 'idle'}), page={'hasMore': False}, turns=[turn])
        stop = dict(schemaVersion=adapter['REPAIR_NONSTART_SCHEMA'], record=record, transcript=transcript)
        retry = adapter['retry_interrupted_launch']
        with patch.dict(retry.__globals__, _launch_claim_source=lambda state, request: copy.deepcopy(state),
                        _match_prepared_launch=lambda state, full: None):
            # When the stop contains another operation, a truncated command, a partial turn, or a different Step.
            extra = copy.deepcopy(stop)
            extra['transcript']['turns'][0]['items'].insert(2, dict(type='fileChange'))
            truncated = copy.deepcopy(stop)
            truncated['transcript']['turns'][0]['items'][0]['commandTruncated'] = True
            partial = copy.deepcopy(stop)
            partial['transcript']['turns'][0]['nextItemCursor'] = 'more-items'
            crossed = copy.deepcopy(state)
            crossed['request']['work']['step_identity'] = 'other'
            # Then each stop is insufficient to authorize a successor.
            for observation in (extra, truncated):
                with self.assertRaisesRegex(ValueError, 'other than reading'):
                    retry(state, dict(availability='available'), observation)
            with self.assertRaisesRegex(ValueError, 'Complete terminal repair worker'):
                retry(state, dict(availability='available'), partial)
            with self.assertRaisesRegex(ValueError, 'Step review that issued the repair'):
                retry(crossed, dict(availability='available'), stop)

            # When the issued candidate or its pinned tree disagrees with the retained review.
            for field in ('head', 'tree', 'candidateTree'):
                with self.subTest(field=field):
                    changed = copy.deepcopy(state)
                    if field == 'candidateTree':
                        changed['pinnedWork'][field] = '0' * 40
                    else:
                        changedwork = changed['request']['work']
                        changedwork['candidate'] = dict(changedwork['candidate'], **{field: '0' * 40})
                    # Then the repair must use the same reviewed and pinned staged candidate.
                    with self.assertRaisesRegex(ValueError, 'Issued repair candidate differs'):
                        retry(changed, dict(availability='available'), stop)

            # When the issued candidate matches, then the old original base is irrelevant to the reviewed HEAD.
            self.assertEqual(adapter['_reviewed_repair_candidate'](state),
                             (work['candidate']['head'], work['candidate']['tree']))
            # When an ordinary historical repair has no separate candidate, use its original Step review.
            del work['candidate']
            recovered = retry(state, dict(availability='available'), stop)
            # Then the adapter retains the prepared instructions under one fresh name.
            self.assertEqual(recovered['launch']['task_name'], 'repairer_retry_2')
            self.assertEqual(adapter['_retained_launch_handoff'](recovered), full)


class BoundedReviewHandoffTest(unittest.TestCase):
    def setUp(self):
        # Given the projected shape of DelegateTask Review rev50 and a real staged tree.
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name).resolve()
        self.git('init', '-q')
        self.git('config', 'user.name', 'Reviewer Fixture')
        self.git('config', 'user.email', 'fixture@example.invalid')
        (self.root / '.gitignore').write_text('target/\n')
        self.source = self.root / 'Candidate.scala'
        self.source.write_text('base\n')
        self.git('add', '.')
        self.git('commit', '-qm', 'base')
        self.source.write_text('review candidate\n')
        self.git('add', self.source.name)
        base = self.git('rev-parse', 'HEAD').strip()
        tree = self.git('write-tree').strip()
        self.parent = 'parent-review-host'
        child = 'child-review-worker'
        session = 'delegate:fixture:destination'
        continuation = f'{session}:standalone:50'
        result = 'DelegateTaskWorkResult'
        owner = 'DelegateTaskWorkflow'
        revision = 'delegate-task-business-operation-v1'
        operation = 'submit' + result
        concrete = dict(model='gpt-6.1-terra', effort='high')
        policy = dict(revision=adapter['REVISION'], role='difficult', placement='DELEGATED',
                      candidates=['difficult'], edges={})
        decision = dict(concrete, transport='codex', role='difficult', reason='Retained review choice')
        scope = dict(identity=continuation, kind='Review', purpose='Review bounded changes', base=base,
                     candidate=tree, acceptance=['review checks'], evidence=['fixture@1'], result_type=result,
                     required_paths=[self.source.name])
        profile = dict(dispatch=policy, dispatch_decision=decision, work_scope=scope, mapping_revision=policy['revision'],
                       selection=dict(identity='standard', revision='1', source='default'))
        task_input = dict(task={'source_kind': 'direct'}, delegation={'role': 'destination'},
                          objective=scope['purpose'], conditions=scope['acceptance'], owned_paths=scope['required_paths'],
                          source_references=[dict(identity='fixture', revision='1')])
        work = dict(kind='Review', session=session, source_revision='49', operating_profile=profile,
                    dispatch_root=str(self.root), state=dict(stage='Review', input=task_input,
                                                            candidate=dict(head=base, tree=tree)))
        issued = dict(run_id=session, continuation_id=continuation, expected_revision='50', result_type=result,
                      completion_operation={'operation': operation}, context={'operating_profile': copy.deepcopy(profile)},
                      handle=dict(workflow_identity=owner, workflow_revision=revision, instance_identity=session),
                      execution_requirement={'disposition': dict(placement='DELEGATED', independence='REQUIRED',
                                                                origin_context_identity=f'codex:thread:{self.parent}')})
        request = dict(kind='Request', submit_session_id=session, result_type=result, work=work, issued_work_context=issued)
        reference = dict(schema_version='sm-workflow.retained-work-reference.v1', owner=owner,
                         workflow_revision=revision, completion_operation=operation, session_id=session,
                         identity=continuation, revision='50', resource='sm-workflow-work:fixture')
        self.detail = dict(availability='available', reference=reference, response=request)
        self.artifact = self.root / 'target' / 'request.json'
        self.artifact.parent.mkdir()
        self.artifact.write_text(json.dumps(self.detail))
        self.mapping = dict(revision=policy['revision'], assignments={'difficult': concrete}, edges={})
        self.facts = [dict(concrete, availability='available', source='fixture')]
        self.state = adapter['claim_launch'](self.prepare(self.detail), self.detail)
        original = self.state['launch']
        executor = '/root/' + original['task_name']
        path = Path(self.state['launchHandoff']['path'])
        wrong = path.with_name(path.stem + '-wrong.txt')
        actual = dict(original, message=original['message'].replace(json.dumps(str(path)), json.dumps(str(wrong))))
        turn = dict(id='turn', status='completed')
        actions = [dict(type='commandExecution', command=f'''/bin/zsh -lc "cat '{wrong}'"''',
                        cwd=str(self.root.parent), status='failed', exitCode=1,
                        output=dict(text=f'cat: {wrong}: No such file or directory\n', truncated=False)),
                   dict(type='subAgentActivity', kind='interacted', agentThreadId=self.parent, agentPath='/root'),
                   dict(type='agentMessage', phase='final_answer')]
        event = dict(type='subAgentActivity', kind='completed', agentThreadId=child, agentPath=executor)
        observation = dict(agent=executor, child=child, parent=self.parent, turns=[turn],
                           parentCompletion=dict(threadId=self.parent, event=event))
        record = dict(session=session, continuationId=continuation, revision='50', expectedArguments=original,
                      actualArguments=actual, actualLaunchReturn=dict(task_name=executor), nativeSubmission='none',
                      claimStatus='PREPARED', agentObservation=observation)
        transcript = dict(thread=dict(id=child, status={'type': 'notLoaded'}), page={'hasMore': False},
                          turns=[dict(turn, items=actions)])
        self.stop = dict(schemaVersion=adapter['REVIEW_NONSTART_SCHEMA'], record=record, transcript=transcript)

    def git(self, *arguments):
        return subprocess.run(['git', *arguments], cwd=self.root, capture_output=True, check=True, text=True).stdout

    def prepare(self, detail):
        return adapter['prepare'](detail, self.mapping, self.facts, SCRIPTS.parent, self.root,
                                  request_artifact=str(self.artifact))

    def test_bounded_review_should_keep_exact_assignment_and_offer_one_successor(self):
        # When the caller supplies the complete child and matching parent observation.
        recovered = adapter['retry_interrupted_launch'](self.state, self.detail, self.stop)
        # Then the same prepared work retains its role, model, effort and exact private instructions.
        original = self.state['launch']
        self.assertEqual(recovered['launch']['task_name'], original['task_name'] + '_retry_2')
        self.assertEqual(recovered['launch']['model'], original['model'])
        self.assertEqual(recovered['launch']['reasoning_effort'], original['reasoning_effort'])
        self.assertEqual(recovered['role'], 'review')
        self.assertEqual(recovered['request'], self.detail['response'])
        self.assertEqual(adapter['_retained_launch_handoff'](recovered), self.state['launchHandoff']['fullLaunch'])
        self.assertEqual(adapter['restore'](recovered, self.detail), recovered)
        # When the caller replays either the original claim or the successor.
        # Then both calls refuse to prepare another handoff.
        with self.assertRaisesRegex(ValueError, 'already exists'):
            adapter['retry_interrupted_launch'](self.state, self.detail, self.stop)
        with self.assertRaisesRegex(ValueError, 'pending claim'):
            adapter['retry_interrupted_launch'](recovered, self.detail, self.stop)

    def test_bounded_review_should_refuse_a_different_workflow_or_staged_candidate(self):
        # When the caller crosses the retained owner or revises the candidate.
        detail = copy.deepcopy(self.detail)
        detail['reference']['owner'] = 'GoalTaskWorkflow'
        # Then the owner check refuses a new handoff before any launch.
        with self.assertRaisesRegex(ValueError, 'retained bounded workflow owner'):
            adapter['retry_interrupted_launch'](self.state, detail, self.stop)
        # When the worktree has a different staged candidate.
        self.source.write_text('different staged candidate\n')
        self.git('add', self.source.name)
        # Then the staged-tree check refuses the successor.
        with self.assertRaisesRegex(ValueError, 'Candidate index or working files changed'):
            adapter['retry_interrupted_launch'](self.state, self.detail, self.stop)

    def test_not_loaded_review_should_require_the_matching_parent_and_one_failed_read(self):
        for reason in ('no-parent-completion', 'wrong-parent', 'wrong-child', 'active-parent-event',
                       'wrong-agent', 'extra-worker-action', 'partial-transcript', 'partial-turn', 'truncated-command'):
            with self.subTest(reason=reason):
                # Given a stop with incomplete or crossed evidence, or a substantive action.
                stop = copy.deepcopy(self.stop)
                observation = stop['record']['agentObservation']
                parent = observation['parentCompletion']
                actions = stop['transcript']['turns'][0]['items']
                if reason == 'no-parent-completion':
                    del observation['parentCompletion']
                elif reason == 'wrong-parent':
                    parent['threadId'] = 'other'
                elif reason == 'wrong-child':
                    parent['event']['agentThreadId'] = 'other'
                elif reason == 'active-parent-event':
                    parent['event']['kind'] = 'started'
                elif reason == 'wrong-agent':
                    parent['event']['agentPath'] = '/root/other_reviewer'
                elif reason == 'extra-worker-action':
                    actions.insert(1, dict(type='fileChange'))
                elif reason == 'partial-transcript':
                    stop['transcript']['page']['hasMore'] = True
                elif reason == 'partial-turn':
                    stop['transcript']['turns'][0]['nextItemCursor'] = 'more-items'
                else:
                    actions[0]['commandTruncated'] = True
                # When the caller asks for one successor, then the stop proves no such eligibility.
                with self.assertRaises(ValueError):
                    adapter['retry_interrupted_launch'](self.state, self.detail, stop)
