"""Configuration regression tests; no processes, Docker or database connections."""
import importlib.util
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location('local_stack', Path(__file__).with_name('run-local-stack.py'))
local = importlib.util.module_from_spec(spec)
spec.loader.exec_module(local)


class RuntimeConfigTest(unittest.TestCase):
    def test_compose_preparation_only_attaches_mailpit_during_startup(self):
        docker_spec = importlib.util.spec_from_file_location('docker_stack', Path(__file__).with_name('run-docker-stack.py'))
        stack = importlib.util.module_from_spec(docker_spec)
        docker_spec.loader.exec_module(stack)
        for starting in (False, True):
            with self.subTest(starting=starting), tempfile.TemporaryDirectory() as folder:
                root = Path(folder)
                runtime = dict(SECRET_KEY='s' * 32, NEXTAUTH_SECRET='synthetic', CHECKINN_ENVIRONMENT='supabase')
                values = dict(runtime, SUPABASE_DEV_DATABASES_READY='true', SUPABASE_DEV_INFRA_ISOLATED='true')
                state = dict(prepared=True, session='synthetic', composeProject='synthetic',
                             rabbitContainer='rabbit', redisContainer='redis')

                def docker(*args):
                    if args[:2] == ('network', 'connect'):
                        return ''
                    if 'NetworkSettings' in args[2]:
                        return '{}'
                    return 'healthy' if 'Health' in args[2] else 'synthetic'

                with patch.object(stack, 'ROOT', root), patch.object(stack, 'COMPOSE', root / 'compose.json'), \
                     patch.object(stack.local, 'OWNERS', ()), patch.object(stack.local, 'MODULES', {}), \
                     patch.object(stack.local, 'values', return_value=values), \
                     patch.object(stack.local, 'runtime_values', return_value=runtime), \
                     patch.object(stack.local, 'state', return_value=state), \
                     patch.object(stack.local, 'docker', side_effect=docker) as operation:
                    stack.prepare(require_healthy=starting)
                    connections = [call for call in operation.call_args_list if call.args[:2] == ('network', 'connect')]
                    self.assertEqual(len(connections), int(starting))

    def _prepare_agent(self, runtime_extra=None, values_extra=None):
        import json
        docker_spec = importlib.util.spec_from_file_location('docker_stack', Path(__file__).with_name('run-docker-stack.py'))
        stack = importlib.util.module_from_spec(docker_spec)
        docker_spec.loader.exec_module(stack)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            runtime = dict(SECRET_KEY='s' * 32, NEXTAUTH_SECRET='synthetic', CHECKINN_ENVIRONMENT='supabase')
            runtime.update(runtime_extra or {})
            values = dict(runtime, SUPABASE_DEV_DATABASES_READY='true', SUPABASE_DEV_INFRA_ISOLATED='true',
                          SUPABASE_DEV_RABBIT_USERNAME='synthetic', SUPABASE_DEV_RABBIT_PASSWORD='synthetic',
                          SUPABASE_DEV_RABBIT_VHOST='test', **(values_extra or {}))
            state = dict(prepared=True, session='synthetic', composeProject='synthetic',
                         rabbitContainer='rabbit', redisContainer='redis', ports={'gateway': 8080})

            def docker(*args):
                if 'NetworkSettings' in args[2]:
                    return '{}'
                return 'healthy' if 'Health' in args[2] else 'synthetic'

            with patch.object(stack, 'ROOT', root), patch.object(stack, 'COMPOSE', root / 'compose.json'), \
                 patch.object(stack.local, 'OWNERS', ()), patch.object(stack.local, 'MODULES', {'gateway': 'api-gateway'}), \
                 patch.object(stack.local, 'values', return_value=values), \
                 patch.object(stack.local, 'runtime_values', return_value=runtime), \
                 patch.object(stack.local, 'state', return_value=state), \
                 patch.object(stack.local, 'docker', side_effect=docker):
                stack.prepare(require_healthy=False)
                return json.loads((root / 'compose.json').read_text(encoding='utf-8'))

    def test_agent_is_a_database_free_gateway_only_service_with_shell_only_gemini_values(self):
        config = self._prepare_agent()
        agent = config['services']['ai-agent-service']
        env = agent['environment']
        self.assertNotIn('ports', agent)
        self.assertEqual(config['services']['api-gateway']['environment']['AGENT_SERVICE_URI'], 'http://ai-agent-service:8092')
        forbidden = ('_DB_', 'SPRING_DATASOURCE', 'CANONICAL_', 'sslrootcert', 'GRPC', 'EUREKA', 'RABBIT', 'SUPABASE')
        self.assertEqual([k for k in env if any(word in k for word in forbidden)], [])
        self.assertFalse(any('checkinn-ca' in volume for volume in agent['volumes']))
        self.assertEqual(env['GEMINI_API_KEY'], '${GEMINI_API_KEY:-}')
        for name in ('AGENT_GEMINI_MODEL_VERIFICATION', 'AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION',
                     'AGENT_GEMINI_DATA_TERMS_VERIFICATION', 'AGENT_GEMINI_QUOTA_BILLING_VERIFICATION',
                     'AGENT_GEMINI_TRANSPORT_ACCEPTANCE'):
            self.assertEqual(env[name], '${' + name + ':-NOT_VERIFIED}')
        self.assertNotIn('VERIFIED', [v for k, v in env.items() if k.startswith('AGENT_GEMINI') and k.endswith(('VERIFICATION', 'ACCEPTANCE'))])
        self.assertEqual(env['AGENT_CONVERSATION_STORE'], '${AGENT_CONVERSATION_STORE:-REDIS}')
        self.assertEqual(env['AGENT_NLU'], '${AGENT_NLU:-HYBRID}')
        self.assertEqual(env['AGENT_GEMINI_RPD_LIMIT'], '${AGENT_GEMINI_RPD_LIMIT:-500}')
        # Phase 7 r2: HYBRID contract v3 on for Docker dev, overridable from the shell; the code default stays false.
        self.assertEqual(env['CHECKINN_HYBRID_V3_ENABLED'], '${CHECKINN_HYBRID_V3_ENABLED:-true}')
        self.assertEqual(env['AGENT_GATEWAY_ORIGIN'], 'http://api-gateway:8080')
        self.assertEqual(agent['volumes'], ['ai-agent-rpd:/app/.local'])
        self.assertIn('ai-agent-rpd', config['volumes'])
        self.assertIn('8092/actuator/health', agent['healthcheck']['test'][1])
        # Other services keep the literal-dollar escaping of secrets.
        self.assertEqual(config['services']['api-gateway']['environment']['SECRET_KEY'], 's' * 32)

    def test_agent_fixed_values_are_escaped_like_other_services(self):
        secret = 'a$b' + 's' * 30
        config = self._prepare_agent(runtime_extra={'SECRET_KEY': secret})
        agent_env = config['services']['ai-agent-service']['environment']
        gateway_env = config['services']['api-gateway']['environment']
        self.assertEqual(gateway_env['SECRET_KEY'], 'a$$b' + 's' * 30)
        self.assertEqual(agent_env['SECRET_KEY'], gateway_env['SECRET_KEY'])
        # Only the designed shell references stay unescaped.
        self.assertEqual(agent_env['GEMINI_API_KEY'], '${GEMINI_API_KEY:-}')
        self.assertEqual(agent_env['AGENT_NLU'], '${AGENT_NLU:-HYBRID}')
        self.assertEqual(agent_env['CHECKINN_HYBRID_V3_ENABLED'], '${CHECKINN_HYBRID_V3_ENABLED:-true}')
        self.assertEqual(agent_env['AGENT_GEMINI_TRANSPORT_ACCEPTANCE'], '${AGENT_GEMINI_TRANSPORT_ACCEPTANCE:-NOT_VERIFIED}')

    def test_agent_refuses_gemini_values_in_env_files(self):
        for source in ('runtime', 'values'):
            for name in ('GEMINI_API_KEY', 'AGENT_GEMINI_DATA_TERMS_VERIFICATION'):
                with self.subTest(source=source, name=name), self.assertRaises(AssertionError):
                    extra = {name: 'synthetic'}
                    self._prepare_agent(**({'runtime_extra': extra} if source == 'runtime' else {'values_extra': extra}))

    def test_host_runtime_never_enables_refunds_without_explicit_configuration(self):
        for configured, expected in [(None, 'false'), ('false', 'false'), ('true', 'true')]:
            with self.subTest(configured=configured), tempfile.TemporaryDirectory() as folder:
                root = Path(folder)
                target = root / 'booking-service/target'
                target.mkdir(parents=True)
                (target / 'booking.jar').touch()
                values = dict(SECRET_KEY='synthetic', SUPABASE_DEV_DATABASES_READY='true',
                              SUPABASE_DEV_INFRA_ISOLATED='true', SUPABASE_DEV_REDIS_PORT='6388',
                              SUPABASE_DEV_RABBIT_PORT='5678', SUPABASE_DEV_RABBIT_USERNAME='synthetic',
                              SUPABASE_DEV_RABBIT_PASSWORD='synthetic', SUPABASE_DEV_RABBIT_VHOST='test')
                if configured is not None:
                    values['REFUND_INTERNAL_ENABLED'] = configured
                state = dict(prepared=True, processes={}, composeProject='synthetic',
                             session='synthetic', rabbitContainer='rabbit', redisContainer='redis',
                             ports={'booking': 8084})

                def docker(*args):
                    if args[0] == 'ps':
                        return ''
                    return 'healthy' if 'Health' in args[2] else 'synthetic'

                with patch.object(local, 'ROOT', root), patch.object(local, 'PRIVATE', root), \
                     patch.object(local, 'state', return_value=state), \
                     patch.object(local, 'values', return_value=values), \
                     patch.object(local, 'docker', side_effect=docker), patch.object(local, 'save'), \
                     patch.object(local, 'sandbox_environment', return_value={}), \
                     patch.object(local, 'clean_parent_env', return_value={}), \
                     patch.object(local.subprocess, 'Popen', return_value=SimpleNamespace(pid=42)) as process:
                    local.start(['booking'])
                    self.assertEqual(process.call_args.kwargs['env']['REFUND_INTERNAL_ENABLED'], expected)


if __name__ == '__main__':
    unittest.main()
