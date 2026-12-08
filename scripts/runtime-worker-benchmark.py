#!/usr/bin/env python3
"""Observe disk high-water and asset completion times for the isolated 17 MiB video fixture."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import time

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--maven-wrapper", default="./mvnw")
parser.add_argument("--workers", type=int, default=1, choices=range(1, 17))
args = parser.parse_args()
env = {key: value for key, value in os.environ.items()
       if key in {"PATH", "HOME", "JAVA_HOME", "MAVEN_USER_HOME", "DOCKER_HOST", "HTTP_PROXY",
                  "HTTPS_PROXY", "NO_PROXY", "http_proxy", "https_proxy", "no_proxy"}}
env.update(SPRING_PROFILES_ACTIVE="test", AWS_EC2_METADATA_DISABLED="true")
with tempfile.TemporaryDirectory() as scratch:
    root = Path(scratch)
    output = root / "maven.log"
    # NIO caches the default temp directory during JVM initialization.
    env["JAVA_TOOL_OPTIONS"] = f"-Djava.io.tmpdir={root}"
    peak = 0
    with output.open("w") as log:
        with subprocess.Popen(["bash", args.maven_wrapper, "-B", "-Dapi.version=1.44",
                               "-Druntime.worker.measure=true", f"-Druntime.worker.count={args.workers}",
                               "-Dtest=PrivateAssetIntegrationTest#resumesRealMultipartAndEnforcesReviewModerationAndByteRanges",
                               "test"], env=env, stdout=log, stderr=log) as run:
            while run.poll() is None:
                used = 0
                for pattern in ("private-asset-*.scan", "review-video-*.mp4", "review-poster-*.jpg"):
                    for asset in root.glob(pattern):
                        try:
                            used += asset.stat().st_size
                        except FileNotFoundError:
                            pass
                peak = max(peak, used)
                time.sleep(0.02)
    for line in output.read_text().splitlines():
        if "WORKER_OBSERVED " in line or line.startswith("[ERROR]"):
            print(line)
    print(f"worker_temp_peak_bytes={peak} sampling_period_ms=20")
    if run.returncode == 0 and peak == 0:
        raise SystemExit("No staged video observed during sampling")
    raise SystemExit(run.returncode)
