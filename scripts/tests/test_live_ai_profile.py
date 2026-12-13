import runpy
import unittest
from pathlib import Path


CHECKER = runpy.run_path(Path(__file__).resolve().parents[1] / 'check-live-ai-profile.py')


class LiveAiProfileCheckerSpec(unittest.TestCase):
    session = 'fixture-session'
    continuation = 'fixture-review'
    candidate = 'a' * 40
    provider_attempt = 'fixture-provider-attempt'
    native_attempt = 'fixture-native-attempt'
    provider_result = 'fixture-provider-result'

    def event(self, tool, event, attempt, evidence, disposition='completed', reason='completed', candidate=None):
        digest = CHECKER['digest']
        values = {
            'schema': 'sm-workflow.ai-opportunity-event.v1',
            'workflow': 'goal-phase',
            'workKind': 'ReviewStep',
            'run.sha256': digest(self.session),
            'work.sha256': digest(self.continuation),
            'candidate': candidate or self.candidate,
            'tool': tool,
            'event': event,
            'attempt.sha256': digest(attempt),
            'evidence.sha256': digest(evidence),
            'disposition': disposition,
            'reason': reason,
        }
        return {'label': 'sm-workflow:ai-opportunity',
                **{'ai.route.' + name: value for name, value in values.items()}}

    def check(self, *responses):
        documents = [{'debug': {'calltree': {'nodes': [{'label': 'workflow', 'observations': events}]}}}
                     for events in responses]
        return CHECKER['check_profile'](documents, 'mini-local', self.session, self.candidate, self.continuation)

    def test_joins_provider_completion_and_admission_across_responses(self):
        launch = self.event('local-ollama', 'launched', self.provider_attempt, self.provider_result)
        returned = self.event('local-ollama', 'route-result', self.provider_attempt, self.provider_result)
        completed = self.event('included-ai', 'result', self.native_attempt, self.provider_result)
        admitted = self.event('included-ai', 'result-admitted', self.native_attempt, 'fixture-committed-result',
                              disposition='accept', reason='accept')

        result = self.check([launch, returned, completed], [admitted])
        self.assertEqual(result['route'], 'local-ollama')
        self.assertEqual(result['admissionSha256'], CHECKER['digest']('fixture-committed-result'))

        rejected = self.event('local-ollama', 'route-result', self.provider_attempt, self.provider_result,
                              disposition='failed', reason='provider-structured-result-contract-failed')
        wrong_candidate = dict(admitted, **{'ai.route.candidate': 'b' * 40})
        invalid = [
            ([launch, returned, completed], 'not admitted as accept'),
            ([launch, returned, completed, wrong_candidate], 'not admitted as accept'),
            ([launch, launch, returned, completed, admitted], 'Expected one local-ollama launch'),
            ([launch, rejected, completed, admitted], 'Provider review did not complete'),
        ]
        for events, reason in invalid:
            with self.subTest(reason=reason), self.assertRaisesRegex(ValueError, reason):
                self.check(events)


if __name__ == '__main__':
    unittest.main()
