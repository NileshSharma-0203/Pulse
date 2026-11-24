package dev.pulse.messaging;

/** RabbitMQ topology names. */
public final class Queues {
    private Queues() {}

    public static final String EXCHANGE = "pulse.direct";
    public static final String DLX = "pulse.dlx";
    public static final String EVENTS_EXCHANGE = "pulse.events"; // fanout, for real-time UI updates

    public static final String MONITOR_EXECUTION = "monitor.execution.queue";
    public static final String MONITOR_RETRY = "monitor.retry.queue";
    public static final String MONITOR_DLQ = "monitor.dead-letter.queue";
    public static final String MONITOR_RESULT = "monitor.result.queue";
    public static final String INCIDENT_EVENT = "incident.event.queue";
    public static final String NOTIFICATION_DELIVERY = "notification.delivery.queue";
    public static final String NOTIFICATION_RETRY = "notification.retry.queue";
    public static final String NOTIFICATION_DLQ = "notification.dead-letter.queue";

    public static final String RK_EXECUTION = "monitor.execution";
    public static final String RK_EXECUTION_RETRY = "monitor.execution.retry";
    public static final String RK_EXECUTION_DEAD = "monitor.execution.dead";
    public static final String RK_RESULT = "monitor.result";
    public static final String RK_INCIDENT = "incident.event";
    public static final String RK_NOTIFICATION = "notification.delivery";
    public static final String RK_NOTIFICATION_RETRY = "notification.retry";
    public static final String RK_NOTIFICATION_DEAD = "notification.dead";
}
