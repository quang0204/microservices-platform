package com.quang.identity_service.controller;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.annontation.PreventDuplicate;
import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.response.ContractResponse;
import com.quang.identity_service.dto.response.TemplateResponse;
import com.quang.identity_service.entity.Contract;
import com.quang.identity_service.entity.TemplateFile;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.reponsitory.ContractReponsitory;
import com.quang.identity_service.reponsitory.TemplateFileRepository;
import com.quang.identity_service.reponsitory.UserReponsitory;
import com.quang.identity_service.service.Contract.Contractservice;
import com.quang.identity_service.service.Contract.S3StorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/contracts")
@RequiredArgsConstructor
public class ContractController {

    private final Contractservice contractService;
    private final ContractReponsitory contractRepository;
    private final TemplateFileRepository templateFileRepository;
    private final UserReponsitory userRepository;
    private final S3StorageService s3StorageService;


    @GetMapping("/templates")
    public List<TemplateResponse> listTemplates() {
        return templateFileRepository.findAllByActiveTrueOrderByCreatedDateDesc().stream()
                .map(t -> TemplateResponse.builder()
                        .id(t.getId())
                        .originalFileName(t.getOriginalFileName())
                        .active(t.isActive())
                        .size(t.getSize())
                        .s3Key(t.getS3Key())
                        .createdDate(t.getCreatedDate())
                        .build())
                .toList();
    }


    @PostMapping("/{userId}/generate")
    @PreventDuplicate(prefix = "contract:generate", key = "#userId", includeUsername = false, ttlSeconds = 30)
    public ApiResponse<ContractResponse> createContract(@PathVariable String userId,
                                                        @RequestParam Long templateId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        TemplateFile template = templateFileRepository.findByIdAndActiveTrue(templateId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Mẫu hợp đồng không tồn tại hoặc đã tắt: " + templateId));

        return ApiResponse.<ContractResponse>builder()
                .code(200)
                .message("")
                .result(contractService.createContract(user, template))
                .build();
    }
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<TemplateResponse>uploadFileContract( @RequestParam("file") MultipartFile file,
                                                            @RequestParam("fileName") String fileName,
    @RequestParam("s3Name") String s3Name) throws IOException {
        return ApiResponse.<TemplateResponse>builder()
                .code(200)
                .message("Successfully uploaded template file")
                .result(contractService.uploadtemplateFile(file,fileName,s3Name))
                .build();
    }


    @GetMapping("/{contractId}")
    public ContractResponse getContract(@PathVariable Long contractId) {
        Contract contract = contractRepository.findById(contractId)
                .orElseThrow(() -> new IllegalArgumentException("Contract not found: " + contractId));
        return toResponse(contract);
    }

    private ContractResponse toResponse(Contract contract) {
        String downloadUrl = null;
        if (contract.getContractStatus() == ContractStatus.COMPLETED && contract.getPdfS3Key() != null) {
            downloadUrl = s3StorageService
                    .presignedGetUrl(contract.getPdfS3Key(), Duration.ofMinutes(10))
                    .toString();
        }

        return ContractResponse.builder()
                .id(contract.getId())
                .contractCode(contract.getContractCode())
                .contractName(contract.getContractName())
                .contractStatus(contract.getContractStatus())
                .pdfDownloadUrl(downloadUrl)
                .build();
    }
}
