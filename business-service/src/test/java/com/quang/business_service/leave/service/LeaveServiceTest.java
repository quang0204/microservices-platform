package com.quang.business_service.leave.service;

import com.quang.business_service.leave.enums.LeaveStatus;
import com.quang.business_service.leave.dto.request.LeaveApprovalRequest;
import com.quang.business_service.leave.dto.request.LeaveRequestCreatedEvent;
import com.quang.business_service.leave.dto.request.LeaveRequestCreation;
import com.quang.business_service.leave.dto.response.LeaveRequestReponse;
import com.quang.business_service.leave.entity.LeaveRequest;
import com.quang.business_service.leave.mapper.LeaveRequestMapper;
import com.quang.business_service.leave.repository.LeaveRequestRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LeaveServiceTest {

    @Mock
    private LeaveRequestRepository leaveRequestRepository;
    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    private LeaveService leaveService;

    @BeforeEach
    void setUp() {
        leaveService = new LeaveService(
                leaveRequestRepository,
                Mappers.getMapper(LeaveRequestMapper.class),
                kafkaTemplate);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createLeaveRequestPublishesKafkaEventUsingJwtSubWithoutIdentityDb() {
        setJwt("sub-maker-1", "maker_quang", "maker@gmail.com");
        LeaveRequestCreation req = new LeaveRequestCreation();
        req.setStartTime(LocalDate.now().plusDays(2));
        req.setEndTime(LocalDate.now().plusDays(3));
        req.setReason("Annual leave");

        String id = leaveService.createLeaveRequest(req);

        assertNotNull(id);
        ArgumentCaptor<LeaveRequestCreatedEvent> eventCaptor = ArgumentCaptor.forClass(LeaveRequestCreatedEvent.class);
        verify(kafkaTemplate).send(eq("leave_request_created_topic"), eq(id), eventCaptor.capture());
        assertEquals("sub-maker-1", eventCaptor.getValue().getMakerId());
        assertEquals("maker_quang", eventCaptor.getValue().getMakerName());
        assertEquals("maker@gmail.com", eventCaptor.getValue().getMakerEmail());
    }

    @Test
    void processLeaveRequestBlocksSelfApproval() {
        setJwt("sub-maker-1", "maker_quang", "maker@gmail.com");
        LeaveRequest lr = LeaveRequest.builder()
                .id("lr-1")
                .makerId("sub-maker-1")
                .makerUsername("maker_quang")
                .status(LeaveStatus.PENDING)
                .build();
        when(leaveRequestRepository.findById("lr-1")).thenReturn(Optional.of(lr));

        LeaveApprovalRequest approval = new LeaveApprovalRequest();
        approval.setApproved(true);
        approval.setComment("Self");

        Appexception ex = assertThrows(Appexception.class, () -> leaveService.processLeaveRequest("lr-1", approval));
        assertEquals(ErrorCode.CANNOT_APPROVE_OWN_REQUEST, ex.getErrorCode());
    }

    @Test
    void processLeaveRequestApprovesForDifferentCheckerAndMapsWithMapStruct() {
        setJwt("sub-checker-2", "checker_linh", "checker@gmail.com");
        LeaveRequest lr = LeaveRequest.builder()
                .id("lr-1")
                .makerId("sub-maker-1")
                .makerUsername("maker_quang")
                .createdById("sub-maker-1")
                .status(LeaveStatus.PENDING)
                .build();
        when(leaveRequestRepository.findById("lr-1")).thenReturn(Optional.of(lr));
        when(leaveRequestRepository.save(any(LeaveRequest.class))).thenAnswer(inv -> inv.getArgument(0));

        LeaveApprovalRequest approval = new LeaveApprovalRequest();
        approval.setApproved(true);
        approval.setComment("Approved");

        LeaveRequestReponse response = leaveService.processLeaveRequest("lr-1", approval);

        assertEquals(LeaveStatus.APPROVED, response.getStatus());
        assertEquals("maker_quang", response.getMakerUsername());
        assertEquals("checker_linh", response.getCheckerUsername());
        assertEquals("Approved", response.getCheckerComment());
    }

    private void setJwt(String sub, String username, String email) {
        Jwt jwt = Jwt.withTokenValue("mock-jwt")
                .header("alg", "RS256")
                .subject(sub)
                .claim("preferred_username", username)
                .claim("email", email)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(), username));
    }
}
