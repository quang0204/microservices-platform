package com.quang.identity_service.dto.response;

import lombok.*;
import lombok.experimental.FieldDefaults;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class PageReponse<T> {
    List<T> content;
    int totalPages;
    long totalElements;
    boolean hasNext;
}
