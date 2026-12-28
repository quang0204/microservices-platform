package com.quang.identity_service.mapper;

import com.quang.identity_service.dto.DataExcelExportDTO;
import com.quang.identity_service.entity.Excel.DataExcel;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface DataExcellMapper {
    DataExcelExportDTO toDataExcelExportDTO(DataExcel dataExcel);}
