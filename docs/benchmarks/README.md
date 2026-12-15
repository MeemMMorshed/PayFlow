# Performance measurements

Status: **not measured**. Phase 1 contains no financial endpoints or k6 workloads.
Build duration and test execution time are not payment throughput benchmarks.

Phase 10 will record the Git revision, date, CPU/memory/OS, JVM options, container
limits, database configuration and size, warm-up, dataset, workload, concurrency,
duration, and raw output for every reported result.

Planned workloads: reads, transfers across independent accounts, hot-account
contention, identical idempotency keys, sustained load, and spikes. Measure
throughput, average and p50/p95/p99 latency, error rate, lock waits, pool usage,
consumer lag, outbox backlog, and cache hit rate. Financial invariants must still
hold under load. Optimize only measured bottlenecks and publish before/after data.
