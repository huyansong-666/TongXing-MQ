"""Run only in the local tongxing-dev environment. Leaves the containers up."""
import json, os, subprocess as sp, time, urllib.request
from pathlib import Path
root=Path(__file__).resolve().parents[1]
compose=["docker","compose","-p","tongxing-dev"]
def run(args, timeout=30, capture=False):
    return sp.run(args,cwd=root,check=True,text=True,timeout=timeout,
                  stdout=sp.PIPE if capture else None).stdout
def wait_ready():
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
    end=time.monotonic()+180
    while time.monotonic()<end:
        try:
            for port in (19700,19701,19702):
                with opener.open(f"http://127.0.0.1:{port}/api/v1/health",timeout=3) as res:
                    if res.status!=200: raise ValueError("broker not ready")
            for _ in range(4):
                with opener.open("http://127.0.0.1:18080/api/v1/outings",timeout=4) as res:
                    if not isinstance(json.load(res),list): raise ValueError("unexpected API response")
            return
        except (OSError,ValueError) as e:
            last=e
            time.sleep(2)
    raise TimeoutError("edge or broker unavailable") from last
if __name__=="__main__":
    run(compose+["config","--quiet"])
    run(["node","--check","scripts/e2e-smoke.mjs"])
    try:
        run(["docker","version","--format","{{.Server.Version}}"],15)
    except (sp.CalledProcessError,sp.TimeoutExpired):
        raise SystemExit("BLOCKED: Docker engine unavailable")
    for attempt in range(1,4):
        print(f"Compose build {attempt}/3",flush=True)
        try:
            run(compose+["up","-d","--build"],None)
            break
        except sp.CalledProcessError:
            if attempt==3: raise
            print("Compose did not start, retrying in 20 seconds",flush=True)
            time.sleep(20)
    run(compose+["ps"])
    wait_ready()
    result=run(compose+["exec","-T","redis","redis-cli","PING"],capture=True)
    if result.strip()!="PONG": raise RuntimeError("redis not ready")
    env=dict(os.environ,BASE_URL="http://127.0.0.1:18080")
    env.pop("TRIP_LOCAL_SECOND",None)
    sp.run(["node","scripts/e2e-smoke.mjs"],cwd=root,env=env,timeout=300,check=True)
    print("STACK_PASS")
