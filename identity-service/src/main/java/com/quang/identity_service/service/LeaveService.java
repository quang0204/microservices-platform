package com.quang.identity_service.service;

import com.quang.identity_service.Enums.LeaveStatus;
import com.quang.identity_service.Enums.LeaveType;
import com.quang.identity_service.annontation.PreventDuplicate;
import com.quang.identity_service.dto.request.LeaveApprovalRequest;
import com.quang.identity_service.dto.request.LeaveRequestBulkApprovalRequest;
import com.quang.identity_service.dto.request.LeaveRequestCreatedEvent;
import com.quang.identity_service.dto.request.LeaveRequestCreation;
import com.quang.identity_service.dto.response.LeaveRequestReponse;
import com.quang.identity_service.dto.response.PageReponse;
import com.quang.identity_service.entity.LeaveRequest;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.mapper.LeaveRequestMapper;
import com.quang.identity_service.reponsitory.LeaveRequestRepository;
import com.quang.identity_service.reponsitory.UserReponsitory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;


import org.springframework.data.domain.Pageable;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.quang.identity_service.configuration.KafkaTopicConfig.LEAVE_REQUEST_CREATED_TOPIC;
import static com.quang.identity_service.configuration.KafkaTopicConfig.LEAVE_REQUEST_AUTO_CANCEL_TOPIC;
import static com.quang.identity_service.configuration.KafkaTopicConfig.LEAVE_REQUEST_APPROVE_TOPIC;
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
@Service
public class LeaveService {
    LeaveRequestRepository leaveRequestRepository;
    LeaveRequestMapper leaveRequestMapper;
    UserReponsitory userReponsitory;
    KafkaTemplate<String, Object> kafkaTemplate;

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<Integer> ALLOWED_PAGE_SIZES = Set.of(25, 50, 100);

    // Maker tạo đơn xin nghỉ
    @PreventDuplicate(key = "#requestCreation.startTime+ '_' +#requestCreation.endTime", ttlSeconds = 20, includeUsername = true)
    public String createLeaveRequest(LeaveRequestCreation requestCreation) {
        if (requestCreation.getEndTime().isBefore(requestCreation.getStartTime())) {
            log.error("[createLeaveRequest] Request creation start time is before request end time");
            throw new Appexception(ErrorCode.INVALID_DATE_RANGE);
        }
        if (!requestCreation.getStartTime().isAfter(LocalDate.now(APP_ZONE))) {
            log.error("[createLeaveRequest] Request creation start time is before request start time");
            throw new Appexception(ErrorCode.INVALID_START_DATE);
        }
        String currentUsername = getCurrentUsername();
        User maker = userReponsitory.findByName(currentUsername)
                .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        log.info("[createLeaveRequest] Current username is {}", maker);
        String leaverequestId = UUID.randomUUID().toString();

//        LeaveRequest leaveRequest = LeaveRequest.builder()
//                .maker(maker)
//                .startTime(requestCreation.getStartTime())
//                .endTime(requestCreation.getEndTime())
//                .reason(requestCreation.getReason())
//                .leaveType(LeaveType.HOLIDAY)
//                .status(LeaveStatus.PENDING)
//                .build();
        LeaveRequestCreatedEvent event = LeaveRequestCreatedEvent.builder()
                .leaveRequestId(leaverequestId)
                .startTime(requestCreation.getStartTime())
                .endTime(requestCreation.getEndTime())
                .reason(requestCreation.getReason())
                .makerId(maker.getId())
                .makerEmail("trinhvanquang02042004@gmail.com")
                .build();
        kafkaTemplate.send(LEAVE_REQUEST_CREATED_TOPIC, leaverequestId, event);
//        log.info("[createLeaveRequest] leaveRequest before save {}", leaveRequest);
//        LeaveRequest leaveRequestSaved = leaveRequestRepository.save(leaveRequest);
//        log.info("[createLeaveRequest] leaveRequest after save {}", leaveRequestSaved);
//        return leaveRequestMapper.toResponse(leaveRequestSaved);
        return leaverequestId;
    }

    private String getCurrentUsername() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        return authentication.getName();
    }

    //Xem thông tin của chính minh
    public PageReponse<LeaveRequestReponse> findMyRequests(int pageNumber, int pageSize) {
        if (pageNumber < 1) {
            throw new Appexception(ErrorCode.INVALID_PAGE_NUMBER);
        }
        if (!ALLOWED_PAGE_SIZES.contains(pageSize)) {
            throw new Appexception(ErrorCode.INVALID_PAGE_SIZE);
        }
        String username = getCurrentUsername();
        Pageable pageable = PageRequest.of(pageNumber - 1, pageSize);
        Page<LeaveRequest> pageResult = leaveRequestRepository.findMyRequests(username, pageable);
        List<LeaveRequestReponse> content = pageResult.getContent().stream().map(leaveRequestMapper::toResponse).toList();
        return PageReponse.<LeaveRequestReponse>builder()
                .content(content)
                .totalPages(pageResult.getTotalPages())
                .totalElements(pageResult.getTotalElements())
                .hasNext(pageResult.hasNext())
                .build();
    }

    //Lấy ra danh sách đơn
    public PageReponse<LeaveRequestReponse> getLeaveRequestList(String requestId, int pageNumber, int pageSize,
                                                                String status, String reason, LocalDate startFromDate,
                                                                LocalDate startToDate, LocalDate endFromDate, LocalDate endToDate,
                                                                LocalDate createdFromDate, LocalDate createdToDate) {
        try {
            log.info("[getLeaveRequestList] requestId={}, page={}, pageSize={}, status={}",
                    requestId, pageNumber, pageSize, status);
            if (pageNumber < 1) {
                throw new Appexception(ErrorCode.INVALID_PAGE_NUMBER);
            }
            if (!ALLOWED_PAGE_SIZES.contains(pageSize)) {
                throw new Appexception(ErrorCode.INVALID_PAGE_SIZE);
            }

            Pageable pageable = PageRequest.of(pageNumber - 1, pageSize);
            LocalDateTime createdFromDateTime = createdFromDate != null ? createdFromDate.atStartOfDay() : null;
            LocalDateTime createdToDateTime = createdToDate != null ? createdToDate.plusDays(1).atStartOfDay() : null;


            Page<LeaveRequest> pageResult = leaveRequestRepository.findByFilter
                    (status, reason, startFromDate, startToDate, endFromDate, endToDate, createdFromDateTime, createdToDateTime, pageable);
            List<LeaveRequestReponse> content = pageResult.getContent().stream().map(leaveRequestMapper::toResponse).toList();

            return PageReponse.<LeaveRequestReponse>builder()
                    .content(content)
                    .totalPages(pageResult.getTotalPages())
                    .totalElements(pageResult.getTotalElements())
                    .hasNext(pageResult.hasNext())
                    .build();
        } catch (Appexception ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[getLeaveRequestList] requestId={},unexpected error: {}", requestId, ex.getMessage(), ex);
            throw new Appexception(ErrorCode.UNCATEGORIZE_EXCEPTION);
        }
    }

    //checker : duyệt hoặc từ chối
    public LeaveRequestReponse processLeaveRequest(String requestId, LeaveApprovalRequest request) {
        LeaveRequest leaveRequest = leaveRequestRepository.findById(requestId)
                .orElseThrow(() -> new Appexception(ErrorCode.LEAVE_REQUEST_NOT_EXISTED));
        if (leaveRequest.getStatus() != LeaveStatus.PENDING) {
            throw new Appexception(ErrorCode.LEAVE_REQUEST_ALREADY_PROCESSED);
        }
        String currentUsername = getCurrentUsername();
        if (leaveRequest.getMaker().getName().equals(currentUsername)) {
            throw new Appexception(ErrorCode.CANNOT_APPROVE_OWN_REQUEST);
        }
        User checker = userReponsitory.findByName(currentUsername).
                orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        leaveRequest.setChecker(checker);
        leaveRequest.setStatus(request.isApproved() ? LeaveStatus.APPROVED : LeaveStatus.REJECTED);
        leaveRequest.setComment(request.getComment());

        LeaveRequest updated = leaveRequestRepository.save(leaveRequest);
        return leaveRequestMapper.toResponse(updated);
    }

    //Maker hủy đơn của chính mình
    public void cancelLeaveRequest(String requestId) {
        LeaveRequest leaveRequest = leaveRequestRepository.findById(requestId)
                .orElseThrow(() -> new Appexception(ErrorCode.LEAVE_REQUEST_NOT_EXISTED));
        String currentUsername = getCurrentUsername();
        if (!leaveRequest.getMaker().getName().equals(currentUsername)) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        if (leaveRequest.getStatus() != LeaveStatus.PENDING) {
            throw new Appexception(ErrorCode.LEAVE_REQUEST_ALREADY_PROCESSED);
        }
        leaveRequest.setStatus(LeaveStatus.CANCELED);
        leaveRequestRepository.save(leaveRequest);
    }

    public List<LeaveRequestReponse> generateYearlyWeekends(int year) {
        if (year < LocalDate.now(APP_ZONE).getYear()) {
            throw new Appexception(ErrorCode.INVALID_YEAR);
        }
        if (leaveRequestRepository.existsWeekendByYear(year)) {
            throw new Appexception(ErrorCode.YEAR_ALREADY_GENERATED);
        }
        String currentUsername = getCurrentUsername();
        User maker = userReponsitory.findByName(currentUsername)
                .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        List<LeaveRequest> weekendRequests = buildWeekendLeaveRequests(year, maker);
        List<LeaveRequest> saved = leaveRequestRepository.saveAll(weekendRequests);

        log.info("Generated {} weekend leave requests for year {}", saved.size(), year);

        return saved.stream()
                .map(leaveRequestMapper::toResponse)
                .toList();
    }

    private List<LeaveRequest> buildWeekendLeaveRequests(int year, User maker) {
        List<LeaveRequest> leaveRequests = new ArrayList<>();
        LocalDate startofYear = LocalDate.of(year, 1, 1);
        LocalDate endtofYear = startofYear.of(year, 12, 31);
        LocalDate currentDate = startofYear;
        while (!currentDate.isAfter(endtofYear)) {
            DayOfWeek dayOfWeek = currentDate.getDayOfWeek();
            if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
                LeaveRequest leaveRequest = LeaveRequest.builder()
                        .maker(maker)
                        .status(LeaveStatus.PENDING)
                        .startTime(currentDate)
                        .endTime(currentDate)
                        .reason(dayOfWeek == DayOfWeek.SATURDAY ? "Nghỉ thứ 7" : "Nghỉ Chủ Nhật")
                        .leaveType(LeaveType.WEEKEND)
                        .build();
                leaveRequests.add(leaveRequest);
            }
            currentDate = currentDate.plusDays(1);
        }
        return leaveRequests;
    }

    // Lấy ra ngày nghỉ theo năm
    public List<LeaveRequestReponse> getLeaveRequestsByYear(int year) {
        LocalDate startOfYear = LocalDate.of(year, 1, 1);
        LocalDate endOfYear = LocalDate.of(year, 12, 31);
        List<LeaveRequest> leaveRequests =
                leaveRequestRepository.findAllByYearOrderByStartTime(startOfYear, endOfYear);
        return leaveRequests.stream().map(leaveRequestMapper::toResponse).toList();
    }

    //     ứng với duyệt all bản ghi select chọn
    @Transactional(rollbackFor = Exception.class)
    public List<LeaveRequestReponse> processBulk(LeaveRequestBulkApprovalRequest approvalRequest) {
        if (approvalRequest.getRequestIds() == null || approvalRequest.getRequestIds().isEmpty()) {
            throw new Appexception(ErrorCode.INVALID_REQUEST_IDS);
        }
        String username = getCurrentUsername();
        User checker = userReponsitory.findByName(username).
                orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        List<LeaveRequest> resulss = new ArrayList<>();
        for (String requestIds : approvalRequest.getRequestIds()) {
            LeaveRequest leaveRequest = leaveRequestRepository.findById(requestIds)
                    .orElseThrow(() -> new Appexception(ErrorCode.INVALID_REQUEST_IDS));
            if (leaveRequest.getStatus() != LeaveStatus.PENDING) {
                throw new Appexception(ErrorCode.LEAVE_REQUEST_ALREADY_PROCESSED);
            }
            if (leaveRequest.getMaker().getName().equals(checker.getName())) {
                throw new Appexception(ErrorCode.CANNOT_APPROVE_OWN_REQUEST);
            }
            leaveRequest.setChecker(checker);
            leaveRequest.setStatus(approvalRequest.isApproved() ? LeaveStatus.APPROVED : LeaveStatus.REJECTED);
            leaveRequest.setComment(approvalRequest.getComment());
            resulss.add(leaveRequest);
        }
        List<LeaveRequest> saved = leaveRequestRepository.saveAll(resulss);
        return saved.stream().map(leaveRequestMapper::toResponse).toList();
    }// sẽ dùng 1 câu query để lấy ra những bản ghi pending trong database r duyệt nó


    //    @Transactional(rollbackFor = Exception.class)
//    @Scheduled(cron = "0 */1 * * * *",zone = "Asia/Ho_Chi_Minh")
//    @PreventDuplicate(key = "autoRejectExpiredLeaveRequests",ttlSeconds = 30,includeUsername = false)
//    public void autoRejectExpiredLeaveRequests(){
//        String leaverequestId = UUID.randomUUID().toString();
//        LeaveRequestCreatedEvent event = LeaveRequestCreatedEvent.builder()
//                .leaveRequestId(leaverequestId)
//                .makerEmail("trinhvanquang02042004@gmail.com")
//                .build();
//        kafkaTemplate.send(LEAVE_REQUEST_AUTO_CANCEL_TOPIC,leaverequestId,event);
//    }// sẽ dùng 1 câu query để lấy ra những bản ghi pending trong database r duyệt nó
    @Transactional(rollbackFor = Exception.class)
    public void approveAllLeaveRequests(LeaveApprovalRequest leaveApprovalRequest) {
        List<LeaveRequest> requestList = leaveRequestRepository.findAllByPending(LeaveStatus.PENDING);
        if (requestList.isEmpty()) {
            log.info("Nothing to approve");
            return;
        }
        for (LeaveRequest leaveRequest : requestList) {
            LeaveRequestCreatedEvent event = LeaveRequestCreatedEvent.builder()
                    .leaveRequestId(leaveRequest.getId())
                    .makerEmail("trinhquang02042004@gmail.com")
                    .reason(leaveApprovalRequest.getComment())
                    .leaveStatus(leaveApprovalRequest.isApproved() ? LeaveStatus.APPROVED : LeaveStatus.REJECTED)
                    .build();
            kafkaTemplate.send(LEAVE_REQUEST_APPROVE_TOPIC, leaveRequest.getId(), event);
        }
    }

    //    @Scheduled(cron = "0 48 16 * * *",zone = "Asia/Ho_Chi_Minh")
    @Transactional
    public void selectinsstants() {
        List<LeaveRequest> leaveRequests = leaveRequestRepository.findAllByStatus(LeaveStatus.APPROVED);
        if (leaveRequests.isEmpty()) {
            log.info("Nothing to approve");
            return;
        }
        for (LeaveRequest leaveRequest : leaveRequests) {
            log.info("Selecting instants for " + leaveRequest.getId());

        }
    }
}
