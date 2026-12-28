package com.quang.identity_service.reponsitory;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.entity.Contract;
import io.lettuce.core.dynamic.annotation.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ContractReponsitory extends JpaRepository<Contract, Long> {
    List<Contract> findAllByUserId(String userId);
    List<Contract> findAllByContractStatus(ContractStatus status);
    @Query("""
            select count(c) > 0
            from Contract c
            where c.contractName = :contractName
              and c.contractStatus <> :status
            """)
    boolean existsContractName(@Param("contractName") String contractName,
                               @Param("status") ContractStatus status);
}
