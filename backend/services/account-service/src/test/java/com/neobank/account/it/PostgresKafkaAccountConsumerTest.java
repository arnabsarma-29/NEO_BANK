package com.neobank.account.it;

import com.neobank.account.domain.Account;
import com.neobank.account.domain.AccountTransactionReadModel;
import com.neobank.account.domain.ProcessedEvent;
import com.neobank.account.repository.AccountRepository;
import com.neobank.account.repository.AccountTransactionRepository;
import com.neobank.account.repository.ProcessedEventRepository;
import com.neobank.account.service.AccountLedgerEventConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_PASSWORD", matches = ".+")
@SpringBootTest
@TestPropertySource(properties = {
    "spring.datasource.url=${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5432/neobank_account}",
    "spring.datasource.username=${SPRING_DATASOURCE_USERNAME:neobank_account_app}",
    "spring.datasource.password=${SPRING_DATASOURCE_PASSWORD:account_app}",
    "spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.flyway.user=${FLYWAY_USER:neobank_account_migrator}",
    "spring.flyway.password=${FLYWAY_PASSWORD:account_migrator}",
    "spring.kafka.bootstrap-servers=${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}",
    "spring.kafka.consumer.auto-offset-reset=earliest",
    "spring.kafka.consumer.group-id=account-service-live-verification-group-1",
    "neobank.account.kafka.enabled=true"
})
public class PostgresKafkaAccountConsumerTest {

    private static final Logger log = LoggerFactory.getLogger(PostgresKafkaAccountConsumerTest.class);

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountTransactionRepository accountTransactionRepository;

    @Autowired
    private ProcessedEventRepository processedEventRepository;

    @Autowired
    private AccountLedgerEventConsumer eventConsumer;

    @Test
    @DisplayName("Verify live consumption of Ledger events from Kafka and idempotent Account read-model projections")
    void testLiveConsumptionAndIdempotency() throws Exception {
        log.info("Waiting for AccountLedgerEventConsumer to consume messages from Kafka localhost:9092...");

        // Wait up to 15 seconds for KafkaListener to ingest the 6 events
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            long processedCount = processedEventRepository.count();
            if (processedCount >= 6) {
                break;
            }
            Thread.sleep(500);
        }

        List<ProcessedEvent> processedEvents = processedEventRepository.findAll();
        log.info("Total processed events in neobank_account: {}", processedEvents.size());
        assertThat(processedEvents).hasSizeGreaterThanOrEqualTo(6);

        // 1. Verify Account Balances updated correctly
        Optional<Account> srcAccountOpt = accountRepository.findById("ACC-LIVE-TEST-SRC-01");
        assertThat(srcAccountOpt).isPresent();
        Account srcAccount = srcAccountOpt.get();
        log.info("Source Account balance: {}", srcAccount.getBalance());
        // Initial was 1000, debited 150 (TRF-LIVE-TEST-001) then 100 (TRF-SCH-1426E592) => 750.0000
        assertThat(srcAccount.getBalance()).isEqualByComparingTo(new BigDecimal("750.0000"));

        Optional<Account> dstAccountOpt = accountRepository.findById("ACC-LIVE-TEST-DST-01");
        assertThat(dstAccountOpt).isPresent();
        Account dstAccount = dstAccountOpt.get();
        log.info("Destination Account balance: {}", dstAccount.getBalance());
        // Initial was 200, credited 150 (TRF-LIVE-TEST-001) then 100 (TRF-SCH-1426E592) => 450.0000
        assertThat(dstAccount.getBalance()).isEqualByComparingTo(new BigDecimal("450.0000"));

        // 2. Verify Account Transactions
        List<AccountTransactionReadModel> transactions = accountTransactionRepository.findAll();
        log.info("Total account transactions recorded: {}", transactions.size());
        assertThat(transactions).hasSizeGreaterThanOrEqualTo(4);

        // 3. Verify Idempotency: Replaying an already-processed event MUST return false and cause no changes
        ProcessedEvent sampleProcessed = processedEvents.get(0);
        String duplicatePayload = """
        {
            "eventId": "%s",
            "eventType": "BALANCE_UPDATED",
            "accountId": "ACC-LIVE-TEST-SRC-01",
            "newBalance": 500.0000
        }
        """.formatted(sampleProcessed.getEventId());

        boolean replayed = eventConsumer.consumePayload(duplicatePayload);
        assertThat(replayed)
                .as("Duplicate event delivery must be skipped idempotently")
                .isFalse();

        // Ensure balance did not mutate to 500.0000
        Account srcAfterReplay = accountRepository.findById("ACC-LIVE-TEST-SRC-01").orElseThrow();
        assertThat(srcAfterReplay.getBalance()).isEqualByComparingTo(new BigDecimal("750.0000"));
        assertThat(accountTransactionRepository.count()).isEqualTo(transactions.size());

        log.info("SUCCESS: Live publication, consumption, and idempotency verified against real PostgreSQL and Kafka!");
    }
}
