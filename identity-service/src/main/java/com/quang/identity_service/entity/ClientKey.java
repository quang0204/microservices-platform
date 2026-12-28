package com.quang.identity_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "client_key")
@Getter
@Setter
public class ClientKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String clientId;

    private String keyId;

    @Column(columnDefinition = "TEXT")
    private String publicKey;

    private boolean active = true;

    private LocalDateTime expiredAt;
}