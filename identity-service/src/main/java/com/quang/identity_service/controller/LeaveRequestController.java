package com.quang.identity_service.controller;

import com.quang.identity_service.dto.request.LeaveApprovalRequest;
import com.quang.identity_service.dto.request.LeaveRequestBulkApprovalRequest;
import com.quang.identity_service.dto.request.LeaveRequestCreation;
import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.response.LeaveRequestReponse;
import com.quang.identity_service.dto.response.PageReponse;
import com.quang.identity_service.service.LeaveService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/leave-requests")
@FieldDefaults(level = AccessLevel.PRIVATE)
public class LeaveRequestController {
    private final LeaveService leaveService;
    //Maker tạo đơn
    @PostMapping
    @PreAuthorize("hasRole('MAKER')")
    ApiResponse<String> crateLeaveRequest(@RequestBody LeaveRequestCreation leaveRequestCreation){
        return ApiResponse.<String>builder()
                .code(200)
                .message("Leave request submitted, processing...")
                .result(leaveService.createLeaveRequest(leaveRequestCreation))
                .build();
    }
    //xem lisst đon yêu cầu của chính mình
    @GetMapping("/my-requests")
    ApiResponse<PageReponse<LeaveRequestReponse>> getMyRequests(
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "25") int pageSize
    ){
        return ApiResponse.<PageReponse<LeaveRequestReponse>>builder()
                .code(200)
                .message("My requests")
                .result(leaveService.findMyRequests(pageNumber, pageSize))
                .build();
    } // CHECKER: Xem danh sách đơn duyet
    @GetMapping("/list-leave-request")
    @PreAuthorize("hasRole('CHECKER')")
    ApiResponse<PageReponse<LeaveRequestReponse>> getLeaveRequests(
            @RequestHeader(value = "X-Request-Id",required = false) String requestId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String reason,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startFromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startToDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endFromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endToDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdToDate,
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "25") int pageSize
            ){

        return ApiResponse.<PageReponse<LeaveRequestReponse>>builder()
                .code(200)
                .message("Leave requests")
                .result(leaveService.getLeaveRequestList(requestId,pageNumber,pageSize,status,reason,
                        startFromDate,startToDate,endFromDate,endToDate,createdFromDate,createdToDate))
                .build();
    }
    //Checker duyệt or từ chối
    @PutMapping("/{requestId}/process")
    @PreAuthorize("hasRole('CHECKER')")
    ApiResponse<LeaveRequestReponse> processLeaveRequest
    (@PathVariable("requestId") String requestId,@RequestBody LeaveApprovalRequest leaveApprovalRequest){
       return ApiResponse.<LeaveRequestReponse>builder()
               .code(200)
               .message("Leave request")
               .result(leaveService.processLeaveRequest(requestId,leaveApprovalRequest))
               .build();
    }
    //Hủy đơn của mình
    @DeleteMapping("{requestId}")
    ApiResponse<Void> cancelLeaveRequest(@PathVariable("requestId") String requestId){
        leaveService.cancelLeaveRequest(requestId);
        return ApiResponse.<Void>builder()
                .code(200)
                .message("Delete request")
                .build();
    }
    //Tạo Năm

    @PostMapping("/summary")
    @PreAuthorize("hasRole('MAKER')")
    ApiResponse<List<LeaveRequestReponse>> generateYearLeaveRequest(
            @RequestParam(value = "year", required = false) Integer year){
        int targetYear = (year != null) ? year : LocalDate.now().getYear();
        return ApiResponse.<List<LeaveRequestReponse>>builder()
                .code(200)
                .message("Leave summary")
                .result(leaveService.generateYearlyWeekends(targetYear))
                .build();
    }
    //Get ngày nghỉ trong năm
    @GetMapping("/year/{year}")
    ApiResponse<List<LeaveRequestReponse>> getYearLeaveRequest(
            @PathVariable ("year") int year
    ){
        return ApiResponse.<List<LeaveRequestReponse>>builder()
                .code(200)
                .message("Leave requests of year " + year)
                .result(leaveService.getLeaveRequestsByYear(year))
                .build();
    }
    // Duyệt all requets đơn xin
    @PutMapping("/process-all")
    @PreAuthorize("hasRole('CHECKER')")
    ApiResponse<List<LeaveRequestReponse>> processAllLeaveRequest(
            @RequestBody LeaveRequestBulkApprovalRequest approvalRequest
            ){
        return ApiResponse.<List<LeaveRequestReponse>>builder()
                .code(200)
                .message("All processed")
                .result(leaveService.processBulk(approvalRequest))
                .build();
    }
    //duyệt all request
    @PutMapping("/approveall")
    @PreAuthorize("hasRole('CHECKER')")
    ApiResponse<Void> approveAllLeaveRequest(
            @RequestBody LeaveApprovalRequest leaveApprovalRequest
    ){
        leaveService.approveAllLeaveRequests(leaveApprovalRequest);
        return ApiResponse.<Void>builder()
                .code(200)
                .message("All processed")
                .build();
    }


}
