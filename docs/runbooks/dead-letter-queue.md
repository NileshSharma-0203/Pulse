# Runbook: messages in a dead-letter queue (`PulseDeadLettering`)

Queues: `monitor.dead-letter.queue` (executions/results that exhausted retries), `notification.dead-letter.queue` (alerts that failed permanently or exhausted 6 attempts).

1. Inspect without consuming: RabbitMQ UI → Queues → the DLQ → *Get messages* with **Ack mode: Nack message requeue true**. Note `x-death` headers (reason, original queue, count).
2. Fix the cause first (database outage, broken webhook URL, SMTP credentials …).
3. Replay: RabbitMQ UI → *Shovel* or `rabbitmqadmin` to move messages back to the original exchange/routing key. Consumers are idempotent: a replayed result for an execution that already completed is ignored, and a result carrying a stale lease token is rejected.
4. Discard only after recording why (they are operational data, not customer data).

Known limitation: a database outage longer than the result listener's retry window (~4 s of backoff) dead-letters results instead of retrying indefinitely; they must be replayed manually as above.
