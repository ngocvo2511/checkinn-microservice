"""Run the opt-in LocalBackendRuntimeIntegrationTest with process-local environment only (Batch 10B.6A).

Requires runtime.py topology up WITHOUT the agent jar (the test binds 127.0.0.1:8092 itself). Secrets come from the
Git-ignored private directory and are passed only to the Maven child process; nothing is printed.
"""
import os, subprocess, sys
from pathlib import Path
HERE = Path(__file__).resolve().parent; ROOT = HERE.parents[2]; PRIVATE = ROOT / '.local/evidence/batch-10b6a'
env = {k: v for k, v in os.environ.items() if not k.upper().startswith(('GEMINI', 'GOOGLE', 'SUPABASE', 'AGENT_', 'SPRING_'))}
env.update({'CHECKINN_LOCAL_BACKEND_E2E': 'true', 'CHECKINN_LOCAL_BACKEND_PRIVATE': str(PRIVATE),
            'JWT_SECRET': (PRIVATE / 'jwt-secret.private').read_text().strip(),
            'REDIS_HOST': '127.0.0.1', 'REDIS_PORT': '6390', 'REDIS_PASSWORD': (PRIVATE / 'redis-password.private').read_text().strip()})
log = HERE / (sys.argv[1] if len(sys.argv) > 1 else 'flows-run-v1.log')
with open(log, 'w', encoding='utf-8') as out:
    rc = subprocess.run(['mvn', '-o', '-B', '-ntp', '-pl', 'ai-agent-service', '-Dtest=LocalBackendRuntimeIntegrationTest',
                         '-Dsurefire.failIfNoSpecifiedTests=false', 'test'], cwd=ROOT, env=env, stdout=out, stderr=subprocess.STDOUT, shell=True).returncode
print('exit', rc, 'log', log.name)
