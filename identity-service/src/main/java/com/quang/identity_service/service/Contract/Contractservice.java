package com.quang.identity_service.service.Contract;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.Enums.TemplateStatus;
import com.quang.identity_service.dto.response.ContractResponse;
import com.quang.identity_service.dto.response.TemplateResponse;
import com.quang.identity_service.entity.Contract;
import com.quang.identity_service.entity.ContractJob;
import com.quang.identity_service.entity.TemplateFile;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.event.ContractCreatedEvent;
import com.quang.identity_service.event.TemplateUploadedEvent;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.mapper.ContractsMapper;
import com.quang.identity_service.mapper.TemplateFileMapper;
import com.quang.identity_service.reponsitory.ContractJobReponsitory;
import com.quang.identity_service.reponsitory.ContractReponsitory;
import com.quang.identity_service.reponsitory.TemplateFileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class Contractservice {
    private final ContractReponsitory contractReponsitory;
    private final ContractJobReponsitory  contractJobReponsitory;
    private final TemplateFileRepository templateFileRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final S3StorageService s3StorageService;
    private final TemplateFileMapper templateFileMapper;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final long MAX_FILE_SIZE = 3 * 1024 * 1024;
    @Transactional
    public ContractResponse createContract(User user, TemplateFile templateFile) {
        String contractCode = genarateContractCode();
        Map<String,String> customData = toTemplateData(contractCode,user);
        String contractName = templateFile.getFileName()+" - "+user.getName();
        if(contractReponsitory.existsContractName(contractName,ContractStatus.FAILED)){
            throw new Appexception(ErrorCode.CONTRACT_EXISTED);
        }
        Contract contracts = contractReponsitory.save(Contract.builder()
                        .contractCode(contractCode)
                        .contractName(contractName)
                        .templateFile(templateFile)
                        .user(user)
                        .customData(customData)
                        .contractStatus(ContractStatus.PENDING)
                .build());
        log.info("Created contracts {}",contracts);
        ContractJob contractJob = contractJobReponsitory.save(ContractJob.builder()
                .id(contracts.getId())
                .contract(contracts)
                .status(contracts.getContractStatus())
                .build());
        log.info("Created  contract_job {}", contractJob);
        return ContractResponse.builder()
                .id(contracts.getId())
                .contractCode(contracts.getContractCode())
                .contractName(contracts.getContractName())
                .contractStatus(contracts.getContractStatus())
                .build();
    }
    private String genarateContractCode() {
        String datePart = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE); //yyMMdd
        String randomPart = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        return "HD-" + datePart + "-" + randomPart;
    }
    public static Map<String, String> toTemplateData(String contractCode, User user) {
            LocalDate now = LocalDate.now();
            LocalDate dob = user.getDob();

            Map<String, String> data = new HashMap<>();
            data.put("contract_code", contractCode);
            data.put("day", String.valueOf(now.getDayOfMonth()));
            data.put("month", String.valueOf(now.getMonthValue()));
            data.put("year", String.valueOf(now.getYear()));
            data.put("customer_name", buildFullName(user));
            data.put("birth_year", dob != null ? String.valueOf(dob.getYear()) : "");
            data.put("birth_date", dob != null ? dob.format(DATE_FORMAT) : "");
            return data;
    }
    private static String buildFullName(User user) {
            String first = user.getFirstName() == null ? "" : user.getFirstName().trim();
            String last = user.getLastName() == null ? "" : user.getLastName().trim();
            String full = (last + " " + first).trim();
            return full.isEmpty() ? user.getName() : full;
    }
    @Transactional
    public TemplateResponse uploadtemplateFile(MultipartFile file, String Filename,String s3Name) throws IOException {
        String s3Key = "templates/" + s3Name + ".docx";
        if(s3StorageService.exits(s3Key)||templateFileRepository.exists3Key(s3Key)){
            throw new Appexception(ErrorCode.TEMPLATE_FILE_EXITED);
        }
        if(file == null || file.isEmpty()){
            throw  new Appexception(ErrorCode.FILE_EMPTY);
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new Appexception(ErrorCode.FILE_TOO_LARGE);
        }
        Path tempFile;
        try{
            tempFile = Files.createTempFile("template-upload-", ".docx");
            file.transferTo(tempFile);
        }catch (IOException e){
            log.error("Failed to save template file: {}",e.getMessage());
            throw new Appexception(ErrorCode.FILE_READ_FAILED);
        }
        TemplateFile templateFile = TemplateFile.builder()
                .fileName(Filename)
                .originalFileName(file.getOriginalFilename())
                .size(file.getSize())
                .active(false)
                .templateStatus(TemplateStatus.UPLOADING)
                .build();
        log.info("Uploaded template file {}",templateFile);
        TemplateFile savedTemplateFile = templateFileRepository.save(templateFile);

        eventPublisher.publishEvent(new TemplateUploadedEvent(savedTemplateFile.getId(),tempFile.toString(),s3Key));
        return  templateFileMapper.toResponse(savedTemplateFile);

    }


}
