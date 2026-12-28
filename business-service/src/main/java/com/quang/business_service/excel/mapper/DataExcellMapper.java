package com.quang.business_service.excel.mapper;

import com.quang.business_service.excel.dto.DataExcelExportDTO;
import com.quang.business_service.excel.entity.DataExcel;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface DataExcellMapper {
    DataExcelExportDTO toDataExcelExportDTO(DataExcel dataExcel);}
