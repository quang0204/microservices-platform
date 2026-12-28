package com.quang.identity_service.dto.response;

import java.time.LocalDate;
import java.util.Set;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@Builder
@NoArgsConstructor
public class UserResponse {
    String id;
    String name;
    String firstName;
    String lastName;
    LocalDate dob;
    Set<RoleReponse> roles;
}
