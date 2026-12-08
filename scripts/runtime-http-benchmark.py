#!/usr/bin/env python3
"""Measure a packaged backend on disposable loopback MariaDB/Redis with synthetic credentials."""
import argparse
import concurrent.futures
import contextlib
import json
import math
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.request


@contextlib.contextmanager
def container(image, port, *options):
    cid = subprocess.check_output(["docker", "run", "-d", "--rm", "-p", f"127.0.0.1::{port}",
                                   *options, image], text=True).strip()
    try:
        address = subprocess.check_output(["docker", "port", cid, str(port)], text=True).strip()
        yield int(address.rsplit(":", 1)[1])
    finally:
        subprocess.run(["docker", "stop", cid], check=True, stdout=subprocess.DEVNULL)


class LocalRequestsOnly(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}), LocalRequestsOnly())


def request(url):
    start = time.monotonic()
    try:
        with HTTP.open(url, timeout=10) as result:
            result.read()
            ok = result.status == 200
    except OSError:
        ok = False
    return (time.monotonic() - start) * 1000, ok


def benchmark(args, directory, db_port, redis_port):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    env = dict(PATH=os.environ["PATH"], SPRING_PROFILES_ACTIVE=args.profile, SERVER_PORT=str(port),
               SERVER_ADDRESS="127.0.0.1", DB_URL=f"jdbc:mariadb://127.0.0.1:{db_port}/fixture",
               DB_USERNAME="fixture", DB_PASSWORD="synthetic", REDIS_HOST="127.0.0.1", REDIS_PORT=str(redis_port),
               JWT_SECRET="synthetic-signing-key-only-for-local-resource-measurements",
               CORS_ALLOWED_ORIGINS="https://shop.staging-commerce.com" if args.profile == "staging" else "https://shop.commerce-shop.com",
               APP_PROVIDERS_STAGING_PUBLIC_ORIGINS="https://shop.staging-commerce.com",
               SPRING_DATASOURCE_HIKARI_INITIALIZATIONFAILTIMEOUT="60000")
    if args.low_resource:
        env.update(SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE="6", SPRING_DATASOURCE_HIKARI_MINIMUMIDLE="2",
                   SPRING_DATA_REDIS_LETTUCE_POOL_MAXACTIVE="4", SPRING_DATA_REDIS_LETTUCE_POOL_MAXIDLE="2",
                   SPRING_DATA_REDIS_LETTUCE_POOL_MINIDLE="0", SERVER_TOMCAT_THREADS_MAX="24",
                   SERVER_TOMCAT_THREADS_MINSPARE="3", SERVER_TOMCAT_ACCEPTCOUNT="32",
                   APP_ASYNC_AUDIT_CORE_SIZE="1", APP_ASYNC_AUDIT_MAX_SIZE="2", APP_ASYNC_AUDIT_QUEUE_CAPACITY="100",
                   APP_ASYNC_NOTIFICATION_CORE_SIZE="1", APP_ASYNC_NOTIFICATION_MAX_SIZE="2",
                   APP_ASYNC_NOTIFICATION_QUEUE_CAPACITY="100")
    base = f"http://127.0.0.1:{port}"
    with open(directory / "application.log", "w") as log:
        process = subprocess.Popen([args.java, "-Xmx512m", "-XX:ActiveProcessorCount=1",
                                    "-Djava.io.tmpdir=" + str(directory), "-jar", args.jar],
                                   env=env, cwd=directory, stdout=log, stderr=log)
        try:
            deadline = time.monotonic() + 150
            while not request(base + "/actuator/health")[1]:
                if process.poll() is not None or time.monotonic() > deadline:
                    raise RuntimeError("Isolated backend failed health check. " +
                                       (directory / "application.log").read_text()[-2000:])
                time.sleep(0.5)
            url = base + "/api/v1/products?page=0&size=20"
            for _ in range(16):
                if not request(url)[1]:
                    raise RuntimeError("Catalog warmup failed")
            start = time.monotonic()
            with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
                samples = list(executor.map(request, [url] * 200))
            seconds = time.monotonic() - start
            times = sorted(ms for ms, ok in samples)
            status = Path(f"/proc/{process.pid}/status").read_text().splitlines()
            report = dict(profile=args.profile, low_resource=args.low_resource, requests=len(times),
                          errors=sum(not ok for ms, ok in samples), rps=round(len(times) / seconds, 1),
                          **{f"p{q}_ms": round(times[math.ceil(q / 100 * len(times)) - 1], 2) for q in (50, 95, 99)},
                          process=[line for line in status if line.startswith(("VmHWM:", "Threads:"))])
        finally:
            stop = time.monotonic()
            process.terminate()
            try:
                process.wait(timeout=60)
            finally:
                if process.poll() is None:
                    process.kill()
                    process.wait()
        report["shutdown_seconds"] = round(time.monotonic() - stop, 3)
        print(json.dumps(report), flush=True)
        if report["errors"]:
            raise RuntimeError("HTTP requests failed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=lambda p: str(Path(p).resolve(strict=True)))
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--profile", choices=["dev", "staging", "prod"], default="staging")
    parser.add_argument("--low-resource", action="store_true")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as directory, container(
            "mariadb:11.4", 3306, "-e", "MARIADB_RANDOM_ROOT_PASSWORD=1", "-e", "MARIADB_DATABASE=fixture",
            "-e", "MARIADB_USER=fixture", "-e", "MARIADB_PASSWORD=synthetic") as database, container(
            "redis:7.2-alpine", 6379) as redis:
        benchmark(args, Path(directory), database, redis)
