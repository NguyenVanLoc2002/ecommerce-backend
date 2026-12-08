# Runtime resources and staging capacity

Applies to Spring Boot 3.3.4, HikariCP 5.1 and embedded Tomcat 10.1.30. Set native Spring environment variables directly. In native names, remove hyphens and replace dots with underscores. Compose forwards optional variables without setting defaults. The deployed import is shared by staging and production. Dev and test use driver defaults unless a test overrides them.

## Effective baseline and overrides

Measurements used an initialized Tomcat HTTP connector, a started Hikari datasource with a synthetic H2 connection and a Spring-managed LettuceConnectionFactory. Both revisions gave the values below. Hikari columns are max/min and driver milliseconds. Lettuce measurements inspect the client/pool configuration. Pool sizes do not measure live Redis client counts.

| ENV suffix (prepend indicated prefix) | Dev/test | Staging/prod | Type, constraints and effect of increasing |
|---|---:|---:|---|
| **SPRING_DATASOURCE_HIKARI_** MAXIMUMPOOLSIZE | 10 | 20 | Positive connections per replica. More concurrent DB work and sessions. |
| MINIMUMIDLE | follows maximum | 5 | 0..maximum. More warm sessions at rest. |
| CONNECTIONTIMEOUT | 30000 | 20000 | Milliseconds, >=250, 0 selects Hikari's effectively unlimited wait. Longer acquisition stalls more callers. |
| IDLETIMEOUT | 600000 | 600000 | Milliseconds, 0 disables eviction, otherwise >=10000. Retains idle sessions longer in elastic pools. Leave at least 1000 ms below finite lifetime for elastic pools. |
| MAXLIFETIME | 1800000 | 1800000 | Milliseconds, 0 unlimited or >=30000. Longer-lived connections turn over less often. Keep below upstream session lifetime. |
| KEEPALIVETIME | 0 | 60000 | Milliseconds, 0 disabled or >=30000 and below finite lifetime. Longer interval sends fewer probes. |
| VALIDATIONTIMEOUT | 5000 | 3000 | Milliseconds, >=250 and less than acquisition timeout. Longer dead-connection detection. |
| **SPRING_DATA_REDIS_LETTUCE_POOL_** MAXACTIVE | 8 | 16 | Positive connections per pool. More capacity for blocking/dedicated borrowers. |
| MAXIDLE | 8 | 8 | min-idle..max-active. Keeps more idle connections. |
| MINIDLE | 0 | 4 | 0..max-idle. Idle maintenance requires an eviction interval, disabled by default. |
| MAXWAIT | -1ms | -1ms | Duration, -1ms unbounded or >=0. Longer waits increase tail latency when exhausted. |
| **SPRING_DATA_REDIS_** CONNECTTIMEOUT | 10s | 10s | Positive duration up to 2147483647ms. Longer socket establishment deadline. |
| TIMEOUT | 60s | 2s | Positive duration. Longer Redis command deadline. |
| **SERVER_TOMCAT_** THREADS_MAX | 200 | 200 | Positive request threads. More runnable requests, thread stacks and DB contention. |
| THREADS_MINSPARE | 10 | 10 | 1..max. Higher idle thread floor. |
| ACCEPTCOUNT | 100 | 100 | Positive listen backlog, subject to OS limits. A longer backlog can increase wait. |
| MAXCONNECTIONS | 8192 | 8192 | Positive sockets per connector. Increasing needs more file descriptors and buffers. |
| CONNECTIONTIMEOUT | 60s | 60s | Positive duration up to 2147483647ms. Longer waits retain idle sockets longer. |

Legacy deployed server.tomcat.max-threads and min-spare-threads used obsolete names. Their declared 200/10 coincided with connector defaults. The new native keys bind: the override test measures 34/3 threads, backlog 48, 512 connections and 3000ms. Existing scheduler uses one thread, with fixed-delay polls that submit work and return. Keep the scheduler size unchanged when comparing workloads.

| Custom ENV (all profiles) | Audit / notification defaults | Constraints and effect |
|---|---|---|
| APP_ASYNC_{AUDIT,NOTIFICATION}_CORE_SIZE | 2 / 2 | Integer >=1 and <= max. Higher floor runs more tasks before queuing. |
| APP_ASYNC_{AUDIT,NOTIFICATION}_MAX_SIZE | 4 / 8 | Integer >= core. Additional threads start only after queue saturation. |
| APP_ASYNC_{AUDIT,NOTIFICATION}_QUEUE_CAPACITY | 500 / 1000 | Integer >=0. Positive uses bounded LinkedBlockingQueue, zero uses direct handoff. Larger queues retain task arguments longer. |
| APP_ASYNC_{AUDIT,NOTIFICATION}_SHUTDOWN_SECONDS | 10 / 15 | Nonnegative whole seconds. Longer await permits more completion time at shutdown. |
| APP_ASYNC_{AUDIT,NOTIFICATION}_WAIT_ON_SHUTDOWN | true / true | Boolean. True drains accepted tasks on bean destruction. False permits interruption. |
| APP_STORAGE_PRIVATE_ASSETS_WORKER_{SCAN,CLEANUP,POSTER} | 1 / 1 / 1 | Integer 1..16 per kind and replica. Each scheduling tick admits at most one job if a slot is free. Higher settings permit overlap on later ticks. |

The named audit and notification executors retain audit-/notify- prefixes and abort-on-rejection behavior. Audit calls explicitly select their bean. NotificationServiceImpl uses unqualified @Async. In the scheduling-enabled Boot context its tasks ran on SimpleAsyncTaskExecutor on both revisions. Changing the named notification pool does not bound that call path. Routing it to the bounded pool would change overload behavior and needs separate approval.

Workers shut down with shutdownNow. Scan UUID/lease, poster attempt/lease, due-date rechecks under row locks, retries and temporary-file cleanup remain in the existing transaction paths. Cleanup and poster publication can hold a DB connection during storage I/O. Each scan may occupy one ClamAV stream. Each poster can start one FFmpeg child with a 15-second process deadline. Recovered work can run again after the three-minute lease, so slow storage and long pauses still matter.

## Candidate ENV presets

Capacity planning assumptions below are per backend container. Measure with representative assets and notification traffic before approval. ClamAV, Redis and MariaDB have separate budgets. Configure the staging presets explicitly if approved. Values in this section are proposals.

| Preset | Backend CPU / memory assumption | Replicas | Hikari max/min | Redis active/idle/min | Tomcat max/spare/backlog | Audit core/max/queue | Named notify core/max/queue | Scan/cleanup/poster |
|---|---|---:|---|---|---|---|---|---|
| Local | 2 cores / 1.5 GiB | 1 | 10/10 | 8/8/0 | 50/5/50 | 2/4/500 | 2/8/1000 | 1/1/1 |
| Codex Cloud dev | 2 cores / 2 GiB | 1 | 10/5 | 8/4/0 | 50/5/50 | 2/4/500 | 2/8/1000 | 1/1/1 |
| Low-resource Railway | 1 core / 1 GiB | 1 | 6/2 | 4/2/0 | 24/3/32 | 1/2/100 | 1/2/100 | 1/1/1 |
| Standard staging | 2 cores / 2 GiB | 2 | 10/3 | 8/4/1 | 64/6/64 | 2/4/250 | 2/4/500 | 1/1/1 |
| Production starting point | 4 cores / 4 GiB | 3 | 20/5 | 16/8/4 | 200/10/100 | 2/4/500 | 2/8/1000 | 1/1/1 |

Example for the low-resource preset:

```dotenv
SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=6
SPRING_DATASOURCE_HIKARI_MINIMUMIDLE=2
SPRING_DATA_REDIS_LETTUCE_POOL_MAXACTIVE=4
SPRING_DATA_REDIS_LETTUCE_POOL_MAXIDLE=2
SPRING_DATA_REDIS_LETTUCE_POOL_MINIDLE=0
SERVER_TOMCAT_THREADS_MAX=24
SERVER_TOMCAT_THREADS_MINSPARE=3
SERVER_TOMCAT_ACCEPTCOUNT=32
APP_ASYNC_AUDIT_CORE_SIZE=1
APP_ASYNC_AUDIT_MAX_SIZE=2
APP_ASYNC_AUDIT_QUEUE_CAPACITY=100
APP_ASYNC_NOTIFICATION_CORE_SIZE=1
APP_ASYNC_NOTIFICATION_MAX_SIZE=2
APP_ASYNC_NOTIFICATION_QUEUE_CAPACITY=100
```

Budget DB sessions as peak simultaneous replicas (including rolling deploy overlap) × Hikari max plus migrations, monitoring and other clients. Two standard replicas can use 20, three during rollout can use 30. Redis normally multiplexes on a shared connection. Budget additional dedicated pools by operation mode and replica, then check INFO clients under load. HTTP max threads is a concurrency ceiling, while the socket limit includes keep-alives. Reserving DB capacity for workers reduces DB capacity available to HTTP callers.

Queue memory depends on retained argument graphs. At an assumed 8 KiB per queued task, 1500 retained tasks cost about 12 MiB before queue nodes and additional references. Measure retained size with representative payloads. At 1 GiB the image's 75% maximum heap leaves about 256 MiB for metaspace, JIT, thread stacks, direct buffers, native libraries and FFmpeg. For an experiment with more native headroom, explicitly cap heap with JAVA_TOOL_OPTIONS=-Xmx512m. Inspect actual cgroup RSS and JVM flags. Budget temporary space per replica for 100 MiB × (scan slots + poster slots), plus 64 KiB per generated poster and headroom for cleanup lag. A separate scanner needs its own working directory, memory and stream limit.

HTTP shutdown defaults to immediate. The Spring lifecycle phase default is 30s, independent of the two executor waits. An orchestrator termination grace period must also cover queued work and storage calls. Measure SIGTERM with realistic backlogs before setting a platform grace interval. Pending scans rely on the existing lease/retry path.

## Verification

Run RuntimeResourcesTest, RuntimeConnectorTest, NativeResourceValidationTest, AssetWorkerConcurrencyTest and PrivateAssetIntegrationTest using the Maven wrapper. RuntimeResourcesTest starts the Hikari pool and inspects the Lettuce client. The connector probe starts embedded Tomcat on an ephemeral port. The worker tests exercise saturation, interrupts, and asset state transitions. Inspect Hikari MXBeans for active, idle and pending counts, Tomcat protocol handler getters for socket/thread limits, and ThreadPoolExecutor queue length for retained tasks. Never dump the complete Spring Environment.

Run scripts/runtime-search-benchmark.sh on both revisions with identical test instrumentation. It seeds a disposable 2000-product MariaDB, warms 16 queries per scenario, and runs four service clients with 25 searches each. The harness overrides Hikari max to four. It measures the product service and database only. HTTP, Redis, worker latency, storage disk high-water and rejection under notification bursts require separate workloads before approving a staging preset.

BE #150 remains open pending published launcher/fresh-instance verification. Test resources must use isolated synthetic credentials. BE #155 owns staging deployment and verification of replica, memory, disk and shutdown limits.

For a loopback HTTP run, use `python3 scripts/runtime-http-benchmark.py target/ecommerce-backend-0.0.1-SNAPSHOT.jar --profile staging`. Repeat with `--low-resource` to exercise the proposed staging ENV. The runner creates and deletes a fresh MariaDB and Redis for each launch, starts the application with synthetic credentials, warms the public catalog, measures four clients making 200 requests, records process RSS high-water, thread count and SIGTERM elapsed time. The JDK receives a 512 MiB heap ceiling and one reported processor. Use the same JDK and host CPU affinity for a paired comparison.

Use `python3 scripts/runtime-worker-benchmark.py --workers 1` for a disposable MariaDB, Redis, S3-compatible storage, ClamAV and FFmpeg run. It measures the observed multipart-complete to available interval, subsequent poster observation and deletion to terminal cleanup. These intervals include scheduling and HTTP/test polling. The 20 ms disk sample covers matching staged asset files and may miss shorter peaks. Use the same fixture and instrumentation on the base checkout. The lifecycle regression suite also runs at two workers per type.
