package dev.pulse.messaging;

import dev.pulse.config.PulseProperties;
import java.util.Map;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.rabbitmq.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Durable topology. Every work queue dead-letters into {@code pulse.dlx}. Retry queues have no
 * consumers: messages wait out a per-message TTL (exponential backoff) and are then dead-lettered
 * back onto the work queue.
 */
@Configuration
public class RabbitConfig {

    @Bean
    MessageConverter jsonConverter(com.fasterxml.jackson.databind.ObjectMapper mapper) {
        return new Jackson2JsonMessageConverter(mapper);
    }

    @Bean
    DirectExchange pulseExchange() {
        return new DirectExchange(Queues.EXCHANGE, true, false);
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return new DirectExchange(Queues.DLX, true, false);
    }

    @Bean
    FanoutExchange eventsExchange() {
        return new FanoutExchange(Queues.EVENTS_EXCHANGE, true, false);
    }

    private static Queue work(String name, String deadRk) {
        return QueueBuilder.durable(name).withArguments(Map.of(
                "x-dead-letter-exchange", Queues.DLX, "x-dead-letter-routing-key", deadRk)).build();
    }

    private static Queue retry(String name, String backToRk) {
        return QueueBuilder.durable(name).withArguments(Map.of(
                "x-dead-letter-exchange", Queues.EXCHANGE, "x-dead-letter-routing-key", backToRk)).build();
    }

    @Bean Queue executionQueue() { return work(Queues.MONITOR_EXECUTION, Queues.RK_EXECUTION_DEAD); }
    @Bean Queue executionRetryQueue() { return retry(Queues.MONITOR_RETRY, Queues.RK_EXECUTION); }
    @Bean Queue executionDlq() { return QueueBuilder.durable(Queues.MONITOR_DLQ).build(); }
    @Bean Queue resultQueue() { return work(Queues.MONITOR_RESULT, Queues.RK_EXECUTION_DEAD); }
    @Bean Queue incidentEventQueue() { return QueueBuilder.durable(Queues.INCIDENT_EVENT).withArgument("x-max-length", 100000).build(); }
    @Bean Queue notificationQueue() { return work(Queues.NOTIFICATION_DELIVERY, Queues.RK_NOTIFICATION_DEAD); }
    @Bean Queue notificationRetryQueue() { return retry(Queues.NOTIFICATION_RETRY, Queues.RK_NOTIFICATION); }
    @Bean Queue notificationDlq() { return QueueBuilder.durable(Queues.NOTIFICATION_DLQ).build(); }

    @Bean
    Declarables bindings(DirectExchange pulseExchange, DirectExchange deadLetterExchange) {
        return new Declarables(
                BindingBuilder.bind(executionQueue()).to(pulseExchange).with(Queues.RK_EXECUTION),
                BindingBuilder.bind(executionRetryQueue()).to(pulseExchange).with(Queues.RK_EXECUTION_RETRY),
                BindingBuilder.bind(resultQueue()).to(pulseExchange).with(Queues.RK_RESULT),
                BindingBuilder.bind(incidentEventQueue()).to(pulseExchange).with(Queues.RK_INCIDENT),
                BindingBuilder.bind(notificationQueue()).to(pulseExchange).with(Queues.RK_NOTIFICATION),
                BindingBuilder.bind(notificationRetryQueue()).to(pulseExchange).with(Queues.RK_NOTIFICATION_RETRY),
                BindingBuilder.bind(executionDlq()).to(deadLetterExchange).with(Queues.RK_EXECUTION_DEAD),
                BindingBuilder.bind(notificationDlq()).to(deadLetterExchange).with(Queues.RK_NOTIFICATION_DEAD));
    }

    @Bean
    RabbitTemplate rabbitTemplate(ConnectionFactory cf, MessageConverter converter) {
        RabbitTemplate t = new RabbitTemplate(cf);
        t.setMessageConverter(converter);
        t.setMandatory(true);
        return t;
    }

    /** Worker container: concurrency bounds the number of in-flight health checks per instance. */
    @Bean
    SimpleRabbitListenerContainerFactory workerContainerFactory(SimpleRabbitListenerContainerFactoryConfigurer configurer,
                                                                ConnectionFactory cf, PulseProperties props) {
        SimpleRabbitListenerContainerFactory f = new SimpleRabbitListenerContainerFactory();
        configurer.configure(f, cf);
        int c = props.monitoring().workerConcurrency();
        f.setConcurrentConsumers(Math.max(1, c / 2));
        f.setMaxConcurrentConsumers(c);
        f.setPrefetchCount(1); // fair dispatch: a slow target never hoards queued checks
        return f;
    }
}
