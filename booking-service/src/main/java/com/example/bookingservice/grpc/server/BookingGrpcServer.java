package com.example.bookingservice.grpc.server;

import static com.example.bookingservice.contract.UuidContract.*;
import com.example.bookingservice.booking.dto.BookingItemResponse;
import com.example.bookingservice.booking.dto.BookingResponse;
import com.example.bookingservice.booking.dto.CreateBookingItemRequest;
import com.example.bookingservice.booking.dto.CreateBookingRequest;
import com.example.bookingservice.admission.HoldAdmission;
import com.example.bookingservice.admission.Stay;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.security.BookingAccess;
import com.example.bookingservice.grpc.interceptor.GrpcAccess;
import com.example.bookingservice.grpc.BookingGrpcServiceGrpc;
import io.grpc.stub.StreamObserver;

import org.slf4j.MDC;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.stream.Collectors;

@GrpcService
@Slf4j
public class BookingGrpcServer extends BookingGrpcServiceGrpc.BookingGrpcServiceImplBase {

    private final BookingService bookingService;
    private final BookingAccess access;
    private final HoldAdmission admission;

    public BookingGrpcServer(BookingService bookingService, BookingAccess access, HoldAdmission admission) {
        this.bookingService = bookingService;
        this.access = access;
        this.admission = admission;
    }

    @Override
    public void createBooking(com.example.bookingservice.grpc.CreateBookingRequest request, StreamObserver<com.example.bookingservice.grpc.BookingResponse> responseObserver) {
        log.info("[gRPC_CREATE_BOOKING] Request received - userId: {}, hotelId: {}, checkIn: {}, checkOut: {}",
                request.getUserId(), request.getHotelId(), request.getCheckInDate(), request.getCheckOutDate());
        try {
            var actor = GrpcAccess.actor();
            GrpcAccess.require(access.canCreate(actor, request.getUserId()));
            CreateBookingRequest create = CreateBookingRequest.builder()
                    .idempotencyKey(request.getIdempotencyKey())
                    .userId(actor.getName())
                    .hotelId(request.getHotelId())
                    .hotelName(request.getHotelName())
                    .checkInDate(LocalDate.parse(request.getCheckInDate()))
                    .checkOutDate(LocalDate.parse(request.getCheckOutDate()))
                    .adults(request.getAdults())
                    .children(request.getChildren())
                    .contactName(request.getContactName())
                    .contactEmail(request.getContactEmail())
                    .contactPhone(request.getContactPhone())
                    .specialRequests(request.getSpecialRequests())
                    .voucherCode(request.getVoucherCode())
                    .items(request.getItemsList().stream().map(item -> CreateBookingItemRequest.builder()
                            .roomTypeId(item.getRoomTypeId())
                            .roomTypeName(item.getRoomTypeName())
                            .ratePlanId(item.getRatePlanId())
                            .checkInDate(LocalDate.parse(item.getCheckInDate()))
                            .checkOutDate(LocalDate.parse(item.getCheckOutDate()))
                            .quantity(item.getQuantity())
                            .unitPrice(BigDecimal.valueOf(item.getUnitPrice()))
                            .nights(item.getNights())
                            .guestName(item.getGuestName())
                            .cancellationPolicy(item.getCancellationPolicy())
                            .build()).collect(Collectors.toList()))
                    .build();

            BookingResponse booking = admission.withStay(Stay.of(create), () -> bookingService.alreadyCreated(create),
                    () -> bookingService.createBooking(create));
            log.info("[gRPC_CREATE_BOOKING] Booking created successfully - bookingId: {}, userId: {}, hotelId: {}",
                    booking.getId(), booking.getUserId(), booking.getHotelId());
            responseObserver.onNext(toProto(booking));
            responseObserver.onCompleted();
        } catch (Exception ex) {
            log.error("[gRPC_CREATE_BOOKING] Failed to create booking - userId: {}, hotelId: {}, error: {}",
                    request.getUserId(), request.getHotelId(), ex.getMessage(), ex);
            responseObserver.onError(GrpcAccess.error(ex));
        } finally {
            MDC.remove("userId");
        }
    }

    @Override
    public void getLoyaltyBookingState(com.example.bookingservice.grpc.LoyaltyBookingStateRequest request,
            StreamObserver<com.example.bookingservice.grpc.LoyaltyBookingStateResponse> observer) {
        try {
            var actor = GrpcAccess.actor();
            GrpcAccess.require(actor.isAuthenticated() && "user-service".equals(actor.getName())
                    && actor.getAuthorities().stream().anyMatch(a -> "ROLE_USER_SERVICE".equals(a.getAuthority())));
            observer.onNext(com.example.bookingservice.grpc.LoyaltyBookingStateResponse.newBuilder()
                    .setState(bookingService.getLoyaltyBookingState(required(request.getBookingId()), required(request.getUserId()))).build());
            observer.onCompleted();
        } catch (Exception ex) {
            observer.onError(GrpcAccess.error(ex));
        }
    }

    @Override
    public void getCompletedStay(com.example.bookingservice.grpc.CompletedStayRequest request,
            StreamObserver<com.example.bookingservice.grpc.CompletedStayResponse> observer) {
        try {
            var actor = GrpcAccess.actor();
            GrpcAccess.require(actor.isAuthenticated() && "travel-social-service".equals(actor.getName())
                    && actor.getAuthorities().stream().anyMatch(a -> "ROLE_TRAVEL_SOCIAL_SERVICE".equals(a.getAuthority())));
            var stay = bookingService.findCompletedStay(required(request.getBookingId()))
                    .orElseThrow(io.grpc.Status.NOT_FOUND::asRuntimeException);
            observer.onNext(com.example.bookingservice.grpc.CompletedStayResponse.newBuilder()
                    .setUserId(text(stay.userId()))
                    .setHotelId(text(stay.hotelId()))
                    .setCheckInDate(String.valueOf(stay.checkInDate()))
                    .setCheckOutDate(String.valueOf(stay.checkOutDate()))
                    .build());
            observer.onCompleted();
        } catch (Exception ex) {
            observer.onError(GrpcAccess.error(ex));
        }
    }

    @Override
    public void checkReviewEligibility(com.example.bookingservice.grpc.ReviewEligibilityRequest request,
            StreamObserver<com.example.bookingservice.grpc.ReviewEligibilityResponse> observer) {
        try {
            var actor = GrpcAccess.actor();
            GrpcAccess.require(actor.isAuthenticated() && "hotel-service".equals(actor.getName())
                    && actor.getAuthorities().stream().anyMatch(a -> "ROLE_HOTEL_SERVICE".equals(a.getAuthority())));
            boolean eligible = bookingService.isReviewEligible(required(request.getBookingId()), required(request.getGuestId()), required(request.getHotelId()));
            observer.onNext(com.example.bookingservice.grpc.ReviewEligibilityResponse.newBuilder().setEligible(eligible).build());
            observer.onCompleted();
        } catch (Exception ex) {
            observer.onError(GrpcAccess.error(ex));
        }
    }

    @Override
    public void getBooking(com.example.bookingservice.grpc.GetBookingRequest request, StreamObserver<com.example.bookingservice.grpc.BookingResponse> responseObserver) {
        log.info("[gRPC_GET_BOOKING] Request received - bookingId: {}", request.getId());
        try {
            GrpcAccess.require(access.canRead(GrpcAccess.actor(), request.getId()));
            BookingResponse booking = bookingService.getBooking(required(request.getId()));
            log.info("[gRPC_GET_BOOKING] Booking found - bookingId: {}, status: {}", booking.getId(), booking.getStatus());
            responseObserver.onNext(toProto(booking));
            responseObserver.onCompleted();
        } catch (Exception ex) {
            log.error("[gRPC_GET_BOOKING] Failed to get booking - bookingId: {}, error: {}", request.getId(), ex.getMessage(), ex);
            responseObserver.onError(GrpcAccess.error(ex));
        }
    }

    private com.example.bookingservice.grpc.BookingResponse toProto(BookingResponse booking) {
        com.example.bookingservice.grpc.BookingResponse.Builder builder = com.example.bookingservice.grpc.BookingResponse.newBuilder()
                .setId(text(booking.getId()))
                .setUserId(text(booking.getUserId()))
                .setHotelId(text(booking.getHotelId()))
                .setHotelName(booking.getHotelName())
                .setCheckInDate(String.valueOf(booking.getCheckInDate()))
                .setCheckOutDate(String.valueOf(booking.getCheckOutDate()))
                .setAdults(booking.getAdults())
                .setChildren(booking.getChildren())
                .setStatus(booking.getStatus().name())
                .setTotalAmount(booking.getTotalAmount().doubleValue())
                .setPaidAmount(booking.getPaidAmount().doubleValue())
                .setVoucherCode(booking.getVoucherCode() == null ? "" : booking.getVoucherCode())
                .setVoucherDiscount(booking.getVoucherDiscount() == null ? 0D : booking.getVoucherDiscount().doubleValue())
                .setContactName(booking.getContactName())
                .setContactEmail(booking.getContactEmail())
                .setContactPhone(booking.getContactPhone())
                .setSpecialRequests(booking.getSpecialRequests() == null ? "" : booking.getSpecialRequests())
                .setCreatedAt(String.valueOf(booking.getCreatedAt()))
                .setUpdatedAt(String.valueOf(booking.getUpdatedAt()));

        for (BookingItemResponse item : booking.getItems()) {
            builder.addItems(com.example.bookingservice.grpc.BookingItemResponse.newBuilder()
                    .setId(text(item.getId()))
                    .setRoomTypeId(text(item.getRoomTypeId()))
                    .setRoomTypeName(item.getRoomTypeName())
                    .setRatePlanId(item.getRatePlanId())
                    .setCheckInDate(String.valueOf(item.getCheckInDate()))
                    .setCheckOutDate(String.valueOf(item.getCheckOutDate()))
                    .setQuantity(item.getQuantity())
                    .setUnitPrice(item.getUnitPrice().doubleValue())
                    .setNights(item.getNights())
                    .setSubtotal(item.getSubtotal().doubleValue())
                    .setTaxFee(item.getTaxFee() == null ? 0D : item.getTaxFee().doubleValue())
                    .setCancellationPolicy(item.getCancellationPolicy() == null ? "" : item.getCancellationPolicy())
                    .setGuestName(item.getGuestName() == null ? "" : item.getGuestName())
                    .build());
        }
        return builder.build();
    }
}
