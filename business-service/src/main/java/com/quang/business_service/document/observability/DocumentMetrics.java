package com.quang.business_service.document.observability;

import com.quang.business_service.document.enums.ErrorCategory;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.OutboxStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Component;

import java.time.Duration;

// Bộ Micrometer Metrics nghiệp vụ cho Banking Document Generation Platform (xuất qua /actuator/prometheus)
@Component
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DocumentMetrics {

    MeterRegistry registry;
    Counter docxRenderedCounter;
    Counter pdfConvertedCounter;
    Counter outboxPublishFailureCounter;
    Timer docxRenderTimer;
    Timer pdfConvertTimer;

    public DocumentMetrics(
            MeterRegistry registry,
            ConversionJobRepository jobRepository,
            OutboxEventRepository outboxEventRepository) {
        this.registry = registry;
        this.docxRenderedCounter = Counter.builder("document_docx_rendered_total")
                .description("Tổng số file DOCX render thành công")
                .register(registry);
        this.pdfConvertedCounter = Counter.builder("document_pdf_converted_total")
                .description("Tổng số file PDF convert và validate thành công")
                .register(registry);
        this.outboxPublishFailureCounter = Counter.builder("document_outbox_publish_failed_total")
                .description("Tổng số lần Outbox Relay gửi Kafka thất bại")
                .register(registry);
        this.docxRenderTimer = Timer.builder("document_docx_render_duration_seconds")
                .description("Thời gian render DOCX bằng poi-tl")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
        this.pdfConvertTimer = Timer.builder("document_pdf_convert_duration_seconds")
                .description("Thời gian chuyển đổi DOCX -> PDF qua Gotenberg")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);

        Gauge.builder("document_outbox_pending_count", outboxEventRepository,
                        repo -> safeCount(() -> repo.countByStatus(OutboxStatus.PENDING)))
                .description("Số OutboxEvent đang chờ đẩy Kafka")
                .register(registry);
        Gauge.builder("document_job_dead_letter_count", jobRepository,
                        repo -> safeCount(() -> repo.countByStatus(JobStatus.DEAD_LETTER)))
                .description("Số ConversionJob rơi vào DEAD_LETTER cần xử lý")
                .register(registry);
        Gauge.builder("document_job_retry_wait_count", jobRepository,
                        repo -> safeCount(() -> repo.countByStatus(JobStatus.RETRY_WAIT)))
                .description("Số ConversionJob đang chờ retry backoff")
                .register(registry);
    }

    public void recordDocxRendered(long durationMs) {
        docxRenderedCounter.increment();
        docxRenderTimer.record(Duration.ofMillis(Math.max(0, durationMs)));
    }

    public void recordPdfConverted(long durationMs) {
        pdfConvertedCounter.increment();
        pdfConvertTimer.record(Duration.ofMillis(Math.max(0, durationMs)));
    }

    public void recordJobFailure(ProcessingStatus stage, ErrorCategory category) {
        Counter.builder("document_job_failed_total")
                .tag("stage", stage != null ? stage.name() : "UNKNOWN")
                .tag("category", category != null ? category.name() : "UNKNOWN")
                .register(registry)
                .increment();
    }

    public void recordOutboxPublishFailure() {
        outboxPublishFailureCounter.increment();
    }

    private double safeCount(java.util.function.LongSupplier supplier) {
        try {
            return supplier.getAsLong();
        } catch (Exception ex) {
            return -1;
        }
    }
}
