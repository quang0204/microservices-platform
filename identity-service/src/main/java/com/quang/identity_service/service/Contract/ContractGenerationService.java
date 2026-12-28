package com.quang.identity_service.service.Contract;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.Enums.TemplateStatus;
import com.quang.identity_service.configuration.GotenbergConverter;
import com.quang.identity_service.entity.Contract;
import com.quang.identity_service.entity.TemplateFile;
import com.quang.identity_service.event.TemplateUploadedEvent;
import com.quang.identity_service.reponsitory.ContractReponsitory;
import com.quang.identity_service.reponsitory.TemplateFileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ContractGenerationService {

    private final ContractReponsitory contractRepository;
    private final S3StorageService s3StorageService;
    private final GotenbergConverter gotenbergConverter;
    private final TemplateFileRepository templateFileRepository;

    @Async("contractTaskExecutor")
    public void generate(Long contractId) {
        List<Map<String,String>>tabledata = List.of(
                Map.of("Đợt","1","Nội dung","Tạm ứng sau khi ký hợp đồng","Tỷ lệ","30%","Số tiền (VNĐ)","30.000.000"),
                Map.of("Đợt","2","Nội dung","Sau khi bàn giao bản thử nghiệm","Tỷ lệ","20%","Số tiền (VNĐ)","40.000.000"),
                Map.of("Đợt","3","Nội dung","Sau khi nghiệm thu","Tỷ lệ","20%","Số tiền (VNĐ)","30.000.000")
        );
        Contract contract = contractRepository.findById(contractId)
                .orElseThrow(() -> new IllegalStateException("Contract not found: " + contractId));

        updateStatus(contract, ContractStatus.PROCESSING, null);

        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("contract-" + contract.getContractCode() + "-");

            Path templateFile = workDir.resolve("template.docx");
            Path filledFile = workDir.resolve(contract.getContractCode() + ".docx");

            // 1. Tải file mẫu từ S3 về file tạm
            s3StorageService.download(contract.getTemplateFile().getS3Key(), templateFile);

            // 2. Điền dữ liệu vào file mẫu
            Docxfiller.fill(templateFile, filledFile, contract.getCustomData(),tabledata);

            // 3. Gửi file docx đã điền convert
            byte[] filledBytes = Files.readAllBytes(filledFile);
//            byte[] pdfBytes = libreOfficeConverter.convertToPdfBytes(filledBytes);
            byte[] pdfBytes = gotenbergConverter.convertToPdfBytes(
                    filledBytes, filledFile.getFileName().toString());

            // 4. Upload thẳng bytes PDF lên S3
            String pdfKey = "contracts/" + contract.getUser().getId() + "/" + contract.getContractCode() + ".pdf";
            s3StorageService.uploadBytes(pdfKey, pdfBytes, "application/pdf");

            // 5. Cập nhật Contract

            updateStatus(contract, ContractStatus.COMPLETED, null);

            log.info("Generate contract {} thành công qua libreoffice gotenbeg", contract.getContractCode());
        } catch (Exception e) {
            log.error("Generate contract {} thất bại", contract.getContractCode(), e);
            updateStatus(contract, ContractStatus.FAILED, e.getMessage());
        } finally {
            if (workDir != null) {
                FileSystemUtils.deleteRecursively(workDir.toFile());
            }
        }
    }

    private void updateStatus(Contract contract, ContractStatus status, String errorMessage) {
        contract.setContractStatus(status);
        contract.setErrorMessage(errorMessage);
        contractRepository.save(contract);
    }
    @Async("contractTaskExecutor")
    public void uploadTemplateFile(TemplateUploadedEvent event) {
        Path tempFile = Path.of(event.templateFile());
        TemplateFile templateFile = templateFileRepository.findById(event.id()).orElseThrow(()->new IllegalStateException("Template file not found: " + event.id()));
        try {
            s3StorageService.upload(event.s3key(), tempFile, "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            updateStatuss(templateFile.getId(), event.s3key(), TemplateStatus.ACTIVE, true);
        }catch (Exception e) {
            log.error("Upload template file {} failed", event.id(), e);
            updateStatuss(templateFile.getId(), event.s3key(), TemplateStatus.FAILED, false);
        }finally {
            try {
                Files.deleteIfExists(tempFile);
            } catch (Exception e) {
                log.warn("Failed to delete temp file: {}", tempFile);
            }
    }}
    private void updateStatuss(Long templateFileId,String s3Key, TemplateStatus status,boolean acctive) {
        TemplateFile templateFile = templateFileRepository.findById(templateFileId)
                .orElseThrow(() -> new IllegalStateException("TemplateFile not found: " + templateFileId));

        if (s3Key != null) {
            templateFile.setS3Key(s3Key);
        }
        templateFile.setTemplateStatus(status);
        templateFile.setS3Key(s3Key);
        templateFile.setActive(acctive);
        templateFileRepository.save(templateFile);
        log.info("Updated TemplateFile id={}, status={}, active={}", templateFileId, status, acctive);

    }
}
