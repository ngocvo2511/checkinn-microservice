"""Opt-in, loopback-only 10B.7 browser bridge using retained synthetic 10B.6A runtime.
Start local_cluster.py and runtime.py eureka/user/auth/hotel/gateway first; Agent jar must be stopped.
No live model, provisioning, fixture deletion or SQL. Secrets are passed only to the Maven child.
Stop by creating .local/evidence/batch-10b7/browser.stop (runner removes its own stale stop marker).
"""
import importlib.util, os, subprocess
from pathlib import Path
ROOT = Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location('b6runtime', ROOT / 'Docs/ai-agent/local-backend-runtime-integration-v1/runtime.py')
runtime = importlib.util.module_from_spec(spec); spec.loader.exec_module(runtime)
private = ROOT / '.local/evidence/batch-10b7'; private.mkdir(parents=True, exist_ok=True)
stop = private / 'browser.stop'; stop.unlink(missing_ok=True)
env = runtime.common_env()
env.update({'CHECKINN_FRONTEND_BROWSER_RUNTIME':'true', 'CHECKINN_FRONTEND_STOP_FILE':str(stop),
            'AGENT_ENABLED':'true', 'AGENT_PROVIDER':'FAKE', 'AGENT_GEMINI_LIVE_ENABLED':'false'})
with (private / 'browser-runtime.log').open('w', encoding='utf-8') as log:
    rc = subprocess.run(['mvn','-o','-B','-ntp','-pl','ai-agent-service','-Dtest=FrontendBrowserRuntimeTest','test'],
                        cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT, shell=True).returncode
print('browser runtime exit', rc)
raise SystemExit(rc)
