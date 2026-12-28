package com.quang.identity_service.dto.response;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@Builder
@NoArgsConstructor
public class AuthenticationResponse {
    String accesstoken;
    String refreshToken;
    boolean authenticated;
}
