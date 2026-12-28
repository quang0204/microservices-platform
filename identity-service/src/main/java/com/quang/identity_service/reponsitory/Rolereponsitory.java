package com.quang.identity_service.reponsitory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.quang.identity_service.entity.Role;

@Repository
public interface Rolereponsitory extends JpaRepository<Role, String> {}
