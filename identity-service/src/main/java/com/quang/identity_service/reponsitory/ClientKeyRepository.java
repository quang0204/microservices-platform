package com.quang.identity_service.reponsitory;

import com.quang.identity_service.entity.ClientKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface  ClientKeyRepository extends JpaRepository<ClientKey,Long> {
    Optional<ClientKey> findByClientIdAndKeyIdAndActiveTrue(String clientId, String keyId);
}
