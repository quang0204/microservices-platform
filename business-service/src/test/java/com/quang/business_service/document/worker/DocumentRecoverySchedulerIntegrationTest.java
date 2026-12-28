package com.quang.business_service.document.worker;

import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentAuditLog;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.enums.VersionStatus;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.PdfConverterPort;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.DocumentAuditLogRepository;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers
class DocumentRecoverySchedulerIntegrationTest {

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_recovery_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.liquibase.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("document.outbox.poll-ms", () -> "3600000");
        registry.add("document.recovery.lease-poll-ms", () -> "3600000");
    }

    @Autowired DocumentRecoveryScheduler recoveryScheduler;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;
    @Autowired TransactionTemplate transactionTemplate;

    private Long templateId;

    @MockitoBean DocumentStoragePort storagePort;
    @MockitoBean PdfConverterPort pdfConverterPort;
    @MockitoBean KafkaTemplate<String, Object> kafkaTemplate;

    @BeforeEach
    void cleanDb() {
        outboxEventRepository.deleteAll();
        auditLogRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();
        templateId = templateRepository.save(DocumentTemplate.builder()
                .docTypeCode("SECURITIES_CONTRACT")
                .name("Recovery Test Template")
                .versionNo(1)
                .status(VersionStatus.PUBLISHED)
                .requiresApproval(true)
                .ruleKey("DECLARATIVE_V1")
                .s3Bucket("test-bucket")
                .s3Key("templates/test.docx")
                .originalFileName("test.docx")
                .fileSize(128L)
                .checksumSha256("sha-test")
                .createdBy("sub-admin")
                .build()).getId();
    }

    @Test
    void expiredLeaseUnderMaxAttemptsRequeuesJobWithoutChangingAttemptCountOrFencingToken() {
        GeneratedDocument doc = saveDoc(ProcessingStatus.DOCX_GENERATING);
        ConversionJob job = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING)
                .attemptCount(2)
                .maxAttempts(5)
                .fencingToken(2L)
                .leaseOwner("crashed-worker-1")
                .leaseUntil(LocalDateTime.now().minusMinutes(5))
                .nextRetryAt(LocalDateTime.now().minusMinutes(5))
                .build());

        recoveryScheduler.recoverStuckAndDueRetryJobs();

        ConversionJob reloaded = jobRepository.findById(job.getId()).orElseThrow();
        assertEquals(JobStatus.QUEUED, reloaded.getStatus());
        assertNull(reloaded.getLeaseOwner());
        assertNull(reloaded.getLeaseUntil());
        assertEquals(2, reloaded.getAttemptCount(), "Recovery must NOT increment attemptCount");
        assertEquals(2L, reloaded.getFencingToken(), "Recovery must NOT increment fencingToken");

        List<OutboxEvent> events = outboxEventRepository.findAll();
        assertEquals(1, events.size());
        assertEquals(KafkaTopicConfig.DOC_GENERATION_TOPIC, events.getFirst().getTopic());
        assertEquals(doc.getId(), events.getFirst().getAggregateId());
    }

    @Test
    void expiredLeaseAtMaxAttemptsMovesToDeadLetterReleasesLeaseUpdatesDocumentAndRecordsSystemAudit() {
        GeneratedDocument doc = saveDoc(ProcessingStatus.PDF_CONVERTING);
        ConversionJob job = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.PDF_CONVERT)
                .status(JobStatus.RUNNING)
                .attemptCount(5)
                .maxAttempts(5)
                .fencingToken(5L)
                .leaseOwner("crashed-worker-pdf")
                .leaseUntil(LocalDateTime.now().minusMinutes(3))
                .nextRetryAt(LocalDateTime.now().minusMinutes(3))
                .build());

        recoveryScheduler.recoverStuckAndDueRetryJobs();

        ConversionJob reloadedJob = jobRepository.findById(job.getId()).orElseThrow();
        assertEquals(JobStatus.DEAD_LETTER, reloadedJob.getStatus());
        assertNull(reloadedJob.getLeaseOwner());
        assertNull(reloadedJob.getLeaseUntil());
        assertEquals("WORKER_LEASE_EXPIRED_MAX_ATTEMPTS", reloadedJob.getLastErrorCode());
        assertNotNull(reloadedJob.getLastError());

        // Must NOT enqueue outbox event for DEAD_LETTER
        assertEquals(0, outboxEventRepository.count());

        // Document processingStatus updated cleanly; businessStatus untouched
        GeneratedDocument reloadedDoc = documentRepository.findById(doc.getId()).orElseThrow();
        assertEquals(ProcessingStatus.FAILED_CONVERSION, reloadedDoc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, reloadedDoc.getBusinessStatus());
        assertEquals("WORKER_LEASE_EXPIRED_MAX_ATTEMPTS", reloadedDoc.getErrorCode());

        // SYSTEM audit log recorded
        List<DocumentAuditLog> logs = auditLogRepository.findAll();
        assertEquals(1, logs.size());
        assertEquals("SYSTEM", logs.getFirst().getActorId());
        assertEquals("JOB_MOVED_TO_DEAD_LETTER", logs.getFirst().getAction());
        assertEquals(doc.getId(), logs.getFirst().getTargetId());
    }

    @Test
    void dueRetryWaitJobIsRequeuedWhileFutureRetryWaitRemainsUntouched() {
        GeneratedDocument docDue = saveDoc(ProcessingStatus.FAILED_CONVERSION);
        ConversionJob dueJob = jobRepository.save(ConversionJob.builder()
                .documentId(docDue.getId())
                .jobType(JobType.PDF_CONVERT)
                .status(JobStatus.RETRY_WAIT)
                .attemptCount(1)
                .maxAttempts(5)
                .nextRetryAt(LocalDateTime.now().minusSeconds(10))
                .build());

        GeneratedDocument docFuture = saveDoc(ProcessingStatus.FAILED_DOCX);
        ConversionJob futureJob = jobRepository.save(ConversionJob.builder()
                .documentId(docFuture.getId())
                .jobType(JobType.DOCX_GEN)
                .status(JobStatus.RETRY_WAIT)
                .attemptCount(1)
                .maxAttempts(5)
                .nextRetryAt(LocalDateTime.now().plusMinutes(10))
                .build());

        recoveryScheduler.recoverStuckAndDueRetryJobs();

        ConversionJob reloadedDue = jobRepository.findById(dueJob.getId()).orElseThrow();
        assertEquals(JobStatus.QUEUED, reloadedDue.getStatus());
        assertNotNull(reloadedDue.getNextRetryAt());
        assertEquals(1, reloadedDue.getAttemptCount());

        ConversionJob reloadedFuture = jobRepository.findById(futureJob.getId()).orElseThrow();
        assertEquals(JobStatus.RETRY_WAIT, reloadedFuture.getStatus());
        assertNotNull(reloadedFuture.getNextRetryAt());

        List<OutboxEvent> events = outboxEventRepository.findAll();
        assertEquals(1, events.size());
        assertEquals(docDue.getId(), events.getFirst().getAggregateId());
        assertEquals(KafkaTopicConfig.DOC_PDF_CONVERSION_TOPIC, events.getFirst().getTopic());
    }

    @Test
    void concurrentSchedulersWithSkipLockedRecoverEachJobExactlyOnceWithoutDuplicateOutbox() throws Exception {
        int jobCount = 8;
        for (int i = 0; i < jobCount; i++) {
            GeneratedDocument doc = saveDoc(ProcessingStatus.DOCX_GENERATING);
            jobRepository.save(ConversionJob.builder()
                    .documentId(doc.getId())
                    .jobType(JobType.DOCX_GEN)
                    .status(JobStatus.RUNNING)
                    .attemptCount(1)
                    .maxAttempts(5)
                    .leaseOwner("dead-" + i)
                    .leaseUntil(LocalDateTime.now().minusMinutes(2))
                    .nextRetryAt(LocalDateTime.now().minusMinutes(2))
                    .build());
        }

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                recoveryScheduler.recoverStuckAndDueRetryJobs();
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        // Every job transitioned to QUEUED and produced EXACTLY 1 OutboxEvent (no duplicates, no deadlock)
        List<ConversionJob> allJobs = jobRepository.findAll();
        assertEquals(jobCount, allJobs.size());
        assertTrue(allJobs.stream().allMatch(j -> j.getStatus() == JobStatus.QUEUED));
        assertEquals(jobCount, outboxEventRepository.count());
    }

    @Test
    void transactionRollbackRevertsBothJobStatusAndOutboxInsertAtomically() {
        GeneratedDocument doc = saveDoc(ProcessingStatus.DOCX_GENERATING);
        ConversionJob job = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING)
                .attemptCount(1)
                .maxAttempts(5)
                .leaseOwner("crashed-worker")
                .leaseUntil(LocalDateTime.now().minusMinutes(2))
                .nextRetryAt(LocalDateTime.now().minusMinutes(2))
                .build());

        assertThrows(RuntimeException.class, () -> transactionTemplate.executeWithoutResult(status -> {
            recoveryScheduler.recoverStuckAndDueRetryJobs();
            throw new RuntimeException("Simulated DB failure before commit");
        }));

        ConversionJob reloaded = jobRepository.findById(job.getId()).orElseThrow();
        assertEquals(JobStatus.RUNNING, reloaded.getStatus(), "Job status must roll back to RUNNING");
        assertEquals("crashed-worker", reloaded.getLeaseOwner());
        assertEquals(0, outboxEventRepository.count(), "Outbox event must roll back together with job");
    }

    private GeneratedDocument saveDoc(ProcessingStatus processingStatus) {
        String id = UUID.randomUUID().toString();
        return documentRepository.save(GeneratedDocument.builder()
                .id(id)
                .documentNo("SECURI-REC-" + id.substring(0, 6))
                .idempotencyKey("idem-" + id)
                .payloadHash("hash-" + id)
                .templateId(templateId)
                .docTypeCode("SECURITIES_CONTRACT")
                .businessRefId("REF-" + id.substring(0, 6))
                .ownerUserId("sub-owner")
                .requestPayload(Map.of("amount", 100000000))
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(processingStatus)
                .createdById("sub-maker")
                .createdByUsername("maker")
                .build());
    }
}
