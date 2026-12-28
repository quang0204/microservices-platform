package com.quang.identity_service.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.quang.identity_service.Enums.ContractStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ContractResponse {
    Long id;
    String contractCode;
    String contractName;
    ContractStatus contractStatus;

    String pdfDownloadUrl;
}
