package com.quang.identity_service.consumer;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.configuration.GotenbergConverter;
import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.entity.Contract;
import com.quang.identity_service.entity.ContractJob;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.reponsitory.ContractJobReponsitory;
import com.quang.identity_service.reponsitory.ContractReponsitory;
import com.quang.identity_service.reponsitory.TemplateFileRepository;
import com.quang.identity_service.service.Contract.Docxfiller;
import com.quang.identity_service.service.Contract.S3StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ContractConsumer {
    private static final int MAX_ATTEMPTS = 3;
    private final ContractReponsitory contractRepository;
    private final ContractJobReponsitory contractJobRepository;
    private final S3StorageService s3StorageService;
    private final GotenbergConverter gotenbergConverter;
    private final TemplateFileRepository templateFileRepository;

    @KafkaListener(topics = KafkaTopicConfig.CONTRACT_GENERATION_TOPIC,
            groupId = "contract-workers",
            concurrency = "5")
    public void generate(String idcontract) {
        Long contractId = Long.valueOf(idcontract);
        List<Map<String,String>>tabledata = List.of(
                Map.of("Đợt","1","Nội dung","Tạm ứng sau khi ký hợp đồng","Tỷ lệ","30%","Số tiền (VNĐ)","30.000.000"),
                Map.of("Đợt","2","Nội dung","Sau khi bàn giao bản thử nghiệm","Tỷ lệ","20%","Số tiền (VNĐ)","40.000.000"),
                Map.of("Đợt","3","Nội dung","Sau khi nghiệm thu","Tỷ lệ","20%","Số tiền (VNĐ)","30.000.000")
        );
        ContractJob contractJob = contractJobRepository.findById(contractId)
                .orElseThrow(()->new Appexception(ErrorCode.USER_NOT_EXIT));
        Contract contract = contractJob.getContract();
        if (contractJob.getStatus() == ContractStatus.COMPLETED) {
            log.info("Contract {} đã COMPLETED, bỏ qua (redelivered message)", contractId);
            return;
        }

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

            byte[] pdfBytes = gotenbergConverter.convertToPdfBytes(
                    filledBytes, filledFile.getFileName().toString());

            // 4. Upload thẳng bytes PDF lên S3
            String pdfKey = "contracts/" + contract.getUser().getId() + "/" + contract.getContractCode() + ".pdf";
            s3StorageService.uploadBytes(pdfKey, pdfBytes, "application/pdf");

            // 5. Cập nhật Contract
            contract.setPdfS3Key(pdfKey);
            updateStatus(contract, ContractStatus.COMPLETED, "Thành Công");
            updateStatus(contract, ContractStatus.COMPLETED, "Thành Công");


            log.info("Generate contract {} thành công qua libreoffice gotenbeg", contract.getContractCode());
        } catch (Exception e) {
            log.error("Generate contract {} lỗi",contractId, e);
            updateStatus(contractJob, ContractStatus.FAILED, e.getMessage());
            updateStatus(contract, ContractStatus.FAILED, e.getMessage());
        } finally {
            if (workDir != null) {
                FileSystemUtils.deleteRecursively(workDir.toFile());
            }
        }
    }
    private void updateStatus(Contract contract, ContractStatus status,String errorMessage) {
        contract.setContractStatus(status);
        contract.setErrorMessage(errorMessage);
        contractRepository.save(contract);
    }
    private void updateStatus(ContractJob contractJob ,  ContractStatus status, String errorMessage) {
        contractJob.setStatus(status);
        contractJob.setErrorMessage(errorMessage);
        contractJobRepository.save(contractJob);
    }
}