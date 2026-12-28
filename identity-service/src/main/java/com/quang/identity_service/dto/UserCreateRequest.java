package com.quang.identity_service.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.Size;

import com.quang.identity_service.Validator.DobConstrains;

import lombok.AccessLevel;
import lombok.Data;
import lombok.experimental.FieldDefaults;

@Data
@FieldDefaults(level = AccessLevel.PRIVATE)
public class UserCreateRequest {
    @Size(min = 3, message = "Usename_Ivalid")
    String name;

    @Size(min = 6, message = "Invalid_Password")
    String password;

    String firstName;
    String lastName;

    @DobConstrains(min = 5, message = "Dob_IsValid")
    LocalDate dob;
}
