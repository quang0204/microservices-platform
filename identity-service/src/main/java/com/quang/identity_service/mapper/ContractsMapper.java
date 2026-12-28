package com.quang.identity_service.mapper;

import com.quang.identity_service.dto.response.ContractResponse;
import com.quang.identity_service.entity.Contract;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface ContractsMapper {
    @Mapping(target = "pdfDownloadUrl",ignore = true)
    ContractResponse contractsToContractsResponse(Contract contract);
}
