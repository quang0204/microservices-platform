package com.quang.identity_service.reponsitory;

import com.quang.identity_service.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserReponsitory extends JpaRepository<User, String> {
    boolean existsByName(String name);

    @Query("SELECT u.id FROM User u WHERE u.name = :name")
    Optional<String> findIdByName(@Param("name") String name);

    Optional<User> findByName(String name);

    Optional<User> findByKeycloakId(String keycloakId);

    @Query("SELECT u.id FROM User u WHERE u.keycloakId = :keycloakId")
    Optional<String> findIdByKeycloakId(@Param("keycloakId") String keycloakId);
}
