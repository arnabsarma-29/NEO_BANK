package com.neobank.ledger.it;

import com.neobank.ledger.domain.OutboxEvent;
import com.neobank.ledger.domain.OutboxStatus;
import com.neobank.ledger.repository.OutboxEventRepository;
import com.neobank.ledger.service.LedgerOutboxPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_PASSWORD", matches = ".+")
@SpringBootTest
@ActiveProfiles("postgres-it")
@TestPropertySource(properties = {
    "spring.datasource.password=${SPRING_DATASOURCE_PASSWORD:ledger_app}",
    "spring.flyway.password=${FLYWAY_PASSWORD:ledger_migrator}",
    "spring.kafka.bootstrap-servers=${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}",
    "neobank.ledger.outbox.enabled=true"
})
public class PostgresKafkaLedgerOutboxTest {

    private static final Logger log = LoggerFactory.getLogger(PostgresKafkaLedgerOutboxTest.class);

    @Autowired
    private LedgerOutboxPublisher outboxPublisher;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    @DisplayName("Verify live publication of pending outbox events to Kafka localhost:9092")
    void testPublishPendingOutboxEventsLive() {
        List<OutboxEvent> pendingBefore = outboxEventRepository.findByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);
        log.info("Found {} pending outbox event(s) in neobank_ledger before publication", pendingBefore.size());

        int publishedCount = outboxPublisher.publishPendingEvents();
        log.info("Successfully published {} outbox event(s) to Kafka", publishedCount);

        List<OutboxEvent> pendingAfter = outboxEventRepository.findByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);
        assertThat(pendingAfter).isEmpty();

        List<OutboxEvent> publishedEvents = outboxEventRepository.findAll();
        assertThat(publishedEvents).isNotEmpty();
        for (OutboxEvent event : publishedEvents) {
            assertThat(event.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
            assertThat(event.getPublishedAt()).isNotNull();
            log.info("Verified PUBLISHED event: id={}, type={}, topic={}, publishedAt={}",
                    event.getId(), event.getEventType(), event.getPublishedAt());
        }
    }
}
