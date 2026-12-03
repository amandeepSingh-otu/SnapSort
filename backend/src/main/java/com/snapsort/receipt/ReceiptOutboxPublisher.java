package com.snapsort.receipt;

import java.util.concurrent.ExecutionException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Component
class ReceiptOutboxPublisher {
    record Event(long jobId, int attempt, String imageKey) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final String topic;

    ReceiptOutboxPublisher(JdbcClient jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka,
                           ObjectMapper mapper, @Value("${RECEIPT_KAFKA_TOPIC:receipt.uploaded}") String topic) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
        this.mapper = mapper;
        this.topic = topic;
    }

    @Scheduled(fixedDelay = 1000)
    void publishReady() {
        for (int i = 0; i < 32; i++) {
            if (!Boolean.TRUE.equals(tx.execute(status -> publishOne()))) {
                return;
            }
        }
    }

    private boolean publishOne() {
        var next = jdbc.sql("""
                SELECT job_id, attempt, image_key FROM receipt_outbox
                WHERE available_at <= now() ORDER BY available_at, job_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query(Event.class).optional();
        if (next.isEmpty()) {
            return false;
        }
        Event event = next.get();
        try {
            kafka.send(topic, event.jobId() + "/" + event.attempt(), mapper.writeValueAsString(event)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted publishing receipt job " + event.jobId(), e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not publish receipt job " + event.jobId(), e);
        }
        // A crash after the Kafka acknowledgement can replay this same (jobId, attempt).
        jdbc.sql("DELETE FROM receipt_outbox WHERE job_id = :id AND attempt = :attempt")
                .param("id", event.jobId()).param("attempt", event.attempt()).update();
        return true;
    }
}
