# ADR-0002: RabbitMQ for task distribution

**Status:** accepted

## Context
Checks must be spread over a variable number of workers with at-least-once delivery, backpressure
and retry semantics. Options: database polling by workers, Redis streams, Kafka, SQS, RabbitMQ.

## Decision
RabbitMQ (Amazon MQ in AWS) with durable queues, persistent messages, publisher confirms, manual
retry queues (per-message TTL dead-lettering back to the work queue) and dead-letter queues.
Workers use `prefetch=1` for fair dispatch so one slow target can't hoard tasks.

## Consequences
* ✅ Competing consumers and acks map exactly to the problem; queue depth is a direct autoscaling signal.
* ✅ Retry/DLQ topologies are explicit and observable.
* ⚠️ Another stateful component to operate (mitigated by Amazon MQ).
* ⚠️ No replay of history (not needed; the DB is the source of truth).
