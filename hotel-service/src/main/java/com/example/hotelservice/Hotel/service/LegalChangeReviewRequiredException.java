package com.example.hotelservice.Hotel.service;

/** Legal identity of an APPROVED hotel changes only through an admin-reviewed legal change request. */
public class LegalChangeReviewRequiredException extends RuntimeException {
    public static final String CODE = "LEGAL_CHANGE_REVIEW_REQUIRED";

    public LegalChangeReviewRequiredException() {
        super("Khách sạn đã được duyệt: thay đổi giấy tờ pháp lý cần gửi yêu cầu để quản trị viên xét duyệt.");
    }
}
