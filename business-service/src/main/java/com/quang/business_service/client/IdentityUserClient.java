package com.quang.business_service.client;

import com.quang.business_service.client.IdentityUserSnapshot;
import com.quang.common.dto.ApiResponse;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import com.quang.common.security.JwtUserContext;
import com.quang.common.security.SecurityConstants;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

// Client giao tiếp REST nội bộ sang identity-service để lấy thông tin user khi tạo hợp đồng cho user khác
@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class IdentityUserClient {

    static final ParameterizedTypeReference<ApiResponse<IdentityUserSnapshot>> SNAPSHOT_TYPE =
            new ParameterizedTypeReference<>() {};

    ObjectProvider<RestClient.Builder> restClientBuilderProvider;

    @NonFinal
    @Value("${services.identity-url:http://localhost:8080/identity}")
    String identityServiceUrl;

    @NonFinal
    @Value("${gateway.internal-secret:}")
    String internalSecret;

    @NonFinal
    RestClient restClient;

    private RestClient client() {
        if (restClient == null) {
            restClient = restClientBuilderProvider.getIfAvailable(RestClient::builder).build();
        }
        return restClient;
    }

    public IdentityUserSnapshot resolveUserForContract(String targetUserId) {
        if (JwtUserContext.isCurrentUserId(targetUserId)) {
            Jwt jwt = JwtUserContext.requireCurrentJwt();
            return IdentityUserSnapshot.builder()
                    .id(jwt.getSubject())
                    .keycloakId(jwt.getSubject())
                    .name(JwtUserContext.currentUsername())
                    .firstName(jwt.getClaimAsString("given_name"))
                    .lastName(jwt.getClaimAsString("family_name"))
                    .build();
        }

        try {
            String baseUrl = identityServiceUrl.replaceAll("/+$", "");
            ApiResponse<IdentityUserSnapshot> response = client().get()
                    .uri(baseUrl + "/internal/users/{id}", targetUserId)
                    .header(SecurityConstants.HEADER_INTERNAL_SECRET, internalSecret)
                    .retrieve()
                    .body(SNAPSHOT_TYPE);

            if (response == null || response.getResult() == null) {
                throw new Appexception(ErrorCode.USER_NOT_EXIT);
            }
            return response.getResult();
        } catch (Appexception ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[IdentityUserClient] Failed fetching user {} from identity-service: {}",
                    targetUserId, ex.getMessage());
            throw new Appexception(ErrorCode.USER_NOT_EXIT);
        }
    }
}
