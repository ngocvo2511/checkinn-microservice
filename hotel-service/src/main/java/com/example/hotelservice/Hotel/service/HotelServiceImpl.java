package com.example.hotelservice.Hotel.service;

import com.checkinn.user.grpc.UserResponse;
import com.example.hotelservice.Amenity.dto.response.AmenityItemResponse;
import com.example.hotelservice.Amenity.dto.response.AmenityResponse;
import com.example.hotelservice.Amenity.entity.HotelAmenity;
import com.example.hotelservice.Amenity.entity.HotelAmenityCategory;
import com.example.hotelservice.Amenity.repository.HotelAmenityCategoryRepository;
import com.example.hotelservice.Amenity.repository.HotelAmenityRepository;
import com.example.hotelservice.Amenity.dto.request.AmenityRequest;
import com.example.hotelservice.City.repository.CityRepository;
import com.example.hotelservice.Hotel.dto.request.HotelAddressDto;
import com.example.hotelservice.Hotel.dto.request.HotelCreateRequest;
import com.example.hotelservice.Hotel.dto.request.HotelUpdateRequest;
import com.example.hotelservice.Hotel.dto.response.PendingHotelDetailResponse;
import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Hotel.repository.HotelRepository;
import com.example.hotelservice.Policy.dto.response.PolicyResponse;
import com.example.hotelservice.Policy.dto.request.PolicyRequest;
import com.example.hotelservice.Policy.entity.HotelPolicy;
import com.example.hotelservice.Policy.entity.PolicyCategoryType;
import com.example.hotelservice.Policy.repository.HotelPolicyRepository;
import com.example.hotelservice.Policy.repository.PolicyCategoryTypeRepository;
import com.example.hotelservice.Question.dto.QuestionRequest;
import com.example.hotelservice.Question.dto.QuestionResponse;
import com.example.hotelservice.Question.entity.Question;
import com.example.hotelservice.Question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.example.hotelservice.MediaAsset.service.MediaClient;
import com.example.hotelservice.MediaAsset.repository.MediaAssetRepository;
import com.example.hotelservice.MediaAsset.enums.MediaTargetType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Slf4j
public class HotelServiceImpl implements HotelService {

    private static final int SIGNED_URL_EXPIRY_SECONDS = 300;
    private static final int SEARCH_CITY_BATCH_SIZE = 500;
    private final AccommodationTypeService accommodationTypes;
    private final UserGrpcClient userGrpcClient;
    private final MediaClient mediaClient;
    private final HotelRepository hotelRepository;
    private final HotelPolicyRepository hotelPolicyRepository;
    private final PolicyCategoryTypeRepository policyCategoryTypeRepository;
    private final QuestionRepository questionRepository;
    private final HotelAmenityCategoryRepository hotelAmenityCategoryRepository;
    private final HotelAmenityRepository hotelAmenityRepository;
    private final CityRepository cityRepository;
    private final ObjectMapper objectMapper;
    private final HotelMapper hotelMapper;
    private final MediaAssetRepository mediaAssetRepository;
    private final HotelRevision hotelRevision;

    // ========== CREATE HOTEL ==========
    @Override
    @Transactional
    public Hotel createHotel(HotelCreateRequest request, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.require(request);
        log.info("[CREATE_HOTEL] Creating hotel - ownerId: {}, cityId: {}, name: {}", ownerId, request.cityId(), request.name());
        if (request.accommodationType() == null) throw new IllegalArgumentException("Vui lòng chọn loại hình lưu trú");
        Hotel hotel = new Hotel();
        hotel.setAccommodationType(request.accommodationType());
        hotel.setOwnerId(ownerId);
        hotel.setCityId(request.cityId());
        hotel.setName(request.name());
        hotel.setDescription(request.description());
        hotel.setStarRating(request.starRating());
        HotelAddressDto resolvedAddress = resolveAddress(request.address());
        hotel.setAddress(writeJson(resolvedAddress));
        hotel.setContactEmail(request.contactEmail());
        hotel.setContactPhone(request.contactPhone());
        hotel.setBusinessLicenseNumber(request.businessLicenseNumber());
        hotel.setTaxId(request.taxId());
        hotel.setOperationLicenseNumber(request.operationLicenseNumber());
        hotel.setOwnerIdentityNumber(request.ownerIdentityNumber());

        hotel.setIsActive(false);
        hotel.setApprovedStatus(HotelApprovalStatus.DRAFT);

        hotel = hotelRepository.save(hotel);
    log.info("[CREATE_HOTEL] Hotel created successfully - hotelId: {}, ownerId: {}, name: {}", hotel.getId(), ownerId, hotel.getName());
        Hotel finalHotel = hotel;

        if (request.policies() != null) {
            request.policies().forEach(p -> {
                PolicyCategoryType categoryType = policyCategoryTypeRepository
                        .findByName(p.getCategory())
                        .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy loại chính sách"));
                
                HotelPolicy policy = HotelPolicy.builder()
                        .hotel(finalHotel)
                        .category(categoryType)
                        .content(p.getContent())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                hotelPolicyRepository.save(policy);
            });
        }

        if (request.questions() != null) {
            request.questions().forEach(q -> {
                Question question = Question.builder()
                        .hotel(finalHotel)
                        .question(q.getQuestion())
                        .answer(q.getAnswer())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                questionRepository.save(question);
            });
        }

        if (request.amenityCategories() != null) {
            request.amenityCategories().forEach(catReq -> {
                HotelAmenityCategory cat = HotelAmenityCategory.builder()
                        .hotelId(finalHotel.getId())
                        .title(catReq.getTitle())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                cat = hotelAmenityCategoryRepository.save(cat);

                if (catReq.getAmenities() != null) {
                    HotelAmenityCategory finalCat = cat;
                    catReq.getAmenities().forEach(itemReq -> {
                        HotelAmenity amenity = HotelAmenity.builder()
                                .category(finalCat)
                                .title(itemReq.getTitle())
                                .createdAt(Instant.now())
                                .build();
                        hotelAmenityRepository.save(amenity);
                    });
                }
            });
        }
        return hotel;
    }

    // ========== UPDATE HOTEL ==========
    @Override
    @Transactional
    public Hotel updateHotel(UUID hotelId, HotelUpdateRequest request, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.require(request);
        log.info("[UPDATE_HOTEL] Updating hotel - hotelId: {}, ownerId: {}", hotelId, ownerId);
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền cập nhật khách sạn này.");
        if (hasLegalFields(request)) requireDirectLegalEdit(hotel);

        boolean cityChanged = request.cityId() != null && !request.cityId().equals(hotel.getCityId());
        if (cityChanged && request.address() == null)
            throw new IllegalArgumentException("Đổi thành phố cần cung cấp lại địa chỉ khách sạn.");
        var targetCity = cityChanged ? cityRepository.findById(request.cityId())
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy thành phố")) : null;
        HotelAddressDto newAddress = request.address();
        if (targetCity != null) newAddress = new HotelAddressDto(newAddress.street(), targetCity.getName(), newAddress.country(),
                newAddress.latitude(), newAddress.longitude(), newAddress.coordinateSource());

        if (request.name() != null) hotel.setName(request.name());
        if (request.description() != null) hotel.setDescription(request.description());
        if (request.starRating() != null) hotel.setStarRating(request.starRating());
        if (request.cityId() != null) hotel.setCityId(request.cityId());
        if (request.address() != null) {
            HotelAddressDto resolvedAddress = resolveAddress(newAddress);
            hotel.setAddress(writeJson(resolvedAddress));
        }
        if (request.contactEmail() != null) hotel.setContactEmail(request.contactEmail());
        if (request.contactPhone() != null) hotel.setContactPhone(request.contactPhone());
        if (request.businessLicenseNumber() != null) hotel.setBusinessLicenseNumber(request.businessLicenseNumber());
        if (request.taxId() != null) hotel.setTaxId(request.taxId());
        if (request.operationLicenseNumber() != null) hotel.setOperationLicenseNumber(request.operationLicenseNumber());
        if (request.ownerIdentityNumber() != null) hotel.setOwnerIdentityNumber(request.ownerIdentityNumber());
        if (request.accommodationType() != null) accommodationTypes.proposeLocked(hotel, request.accommodationType(), ownerId);
        if (request.amenityCategories() != null) updateAmenities(hotelId, request.amenityCategories(), ownerId);
        if (request.policies() != null) updatePolicies(hotelId, request.policies(), ownerId);
        if (request.questions() != null) updateQuestions(hotelId, request.questions(), ownerId);
        Hotel saved = hotelRepository.save(hotel);
        log.info("[UPDATE_HOTEL] Hotel updated successfully - hotelId: {}, ownerId: {}", hotelId, ownerId);
        return saved;
    }

    // ========== GET HOTEL ==========
    @Override
    public Hotel getById(UUID hotelId) {
        log.info("[GET_HOTEL] Fetching hotel - hotelId: {}", hotelId);
        return hotelRepository.findById(hotelId)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy khách sạn"));
    }

    @Transactional(readOnly = true)
    @Override
    public com.example.hotelservice.Hotel.dto.response.HotelResponse getDetail(UUID hotelId) {
        return hotelMapper.toPublicHotelResponse(getPublishedById(hotelId));
    }

    @Override
    public Hotel getPublishedById(UUID hotelId) {
        Hotel hotel = getById(hotelId);
        if (!Boolean.TRUE.equals(hotel.getIsActive()) || hotel.getApprovedStatus() != HotelApprovalStatus.APPROVED) {
            throw new EntityNotFoundException("Không tìm thấy khách sạn");
        }
        return hotel;
    }

    @Override
    @Transactional(readOnly = true)
    public com.example.hotelservice.Hotel.dto.response.HotelResponse getPreview(UUID hotelId, UUID requesterId, boolean isAdmin) {
        if (requesterId == null) throw new AccessDeniedException("Authentication required");
        Hotel hotel = getById(hotelId);
        if (!isAdmin && !requesterId.equals(hotel.getOwnerId())) {
            throw new AccessDeniedException("Bạn không có quyền xem khách sạn này.");
        }
        return hotelMapper.toHotelResponse(hotel);
    }

    // ========== OWNER: MY HOTELS ==========
    @Override
    public List<Hotel> getByOwner(UUID ownerId) {
        log.info("[GET_HOTELS_BY_OWNER] Fetching hotels for ownerId: {}", ownerId);
        return hotelRepository.findByOwnerId(ownerId);
    }

    // ========== SEARCH: HOTELS BY CITY ==========
    @Override
    public List<Hotel> getByCity(UUID cityId) {
        log.info("[GET_HOTELS_BY_CITY] Fetching hotels for cityId: {}", cityId);
        return hotelRepository.findByCityIdAndIsActiveTrueAndApprovedStatus(cityId, HotelApprovalStatus.APPROVED);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Hotel> getByCities(java.util.Collection<UUID> cityIds) {
        if (cityIds == null || cityIds.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("City IDs are required");
        var ids=new java.util.ArrayList<>(new java.util.LinkedHashSet<>(cityIds));
        var result=new java.util.ArrayList<Hotel>();
        // Internal parameter chunks keep all requested cities/results, including large provinces.
        for(int offset=0;offset<ids.size();offset+=SEARCH_CITY_BATCH_SIZE)
            result.addAll(hotelRepository.findByCityIdInAndIsActiveTrueAndApprovedStatus(
                    ids.subList(offset,Math.min(offset+SEARCH_CITY_BATCH_SIZE,ids.size())),HotelApprovalStatus.APPROVED));
        return List.copyOf(result);
    }

    // ========== SEARCH: HOTELS BY NAME ==========
    @Override
    public List<Hotel> searchByName(String name) {
        log.info("[SEARCH_HOTELS] Searching hotels by name: {}", name);
        return hotelRepository.findByNameContainingIgnoreCaseAndIsActiveTrueAndApprovedStatus(name, HotelApprovalStatus.APPROVED);
    }

    // ========== SEARCH: HOTELS BY OWNER AND CITY ==========
    @Override
    public List<Hotel> getByOwnerAndCity(UUID ownerId, UUID cityId) {
        log.info("[GET_HOTELS_BY_OWNER_AND_CITY] Fetching hotels - ownerId: {}, cityId: {}", ownerId, cityId);
        return hotelRepository.findByOwnerIdAndCityId(ownerId, cityId);
    }

    // ========== ADMIN: PENDING HOTELS ==========
    @Override
    public List<Hotel> getPendingHotels() {
        log.info("[GET_PENDING_HOTELS] Fetching pending hotels");
        return hotelRepository.findByApprovedStatus(HotelApprovalStatus.PENDING);
    }

    @Override
    public List<Hotel> getAllApprovedHotels() {
        log.info("[GET_APPROVED_HOTELS] Fetching approved hotels");
        return hotelRepository.findByIsActiveTrueAndApprovedStatus(HotelApprovalStatus.APPROVED);
    }

    @Override
    public PendingHotelDetailResponse getPendingHotelDetail(UUID hotelId) {
        log.info("[GET_PENDING_HOTEL_DETAIL] Fetching pending hotel detail - hotelId: {}", hotelId);
        Hotel hotel = getById(hotelId);
        if (hotel.getApprovedStatus() != HotelApprovalStatus.PENDING) {
            throw new IllegalArgumentException("Khách sạn không ở trạng thái chờ duyệt.");
        }
        UserResponse owner = userGrpcClient.GetUserById(hotel.getOwnerId());
        List<PolicyResponse> policies =
                hotelPolicyRepository.findAllByHotelId(hotelId)
                        .stream()
                        .map(p -> PolicyResponse.builder()
                                .category(p.getCategory().getName())
                                .content(p.getContent())
                                .build())
                        .toList();

        List<QuestionResponse> questions = questionRepository.findAllByHotelId(hotelId)
            .stream()
            .map(q -> QuestionResponse.builder()
                .question(q.getQuestion())
                .answer(q.getAnswer())
                .build())
            .toList();
        List<HotelAmenityCategory> categories =
            hotelAmenityCategoryRepository.findAllByHotelId(hotelId);

        List<HotelAmenity> amenities =
            hotelAmenityRepository.findAllByCategoryHotelId(hotelId);

        Map<UUID, List<HotelAmenity>> amenityMap =
                amenities.stream()
                        .collect(Collectors.groupingBy(
                                a -> a.getCategory().getId()
                        ));

        List<AmenityResponse> amenityResponses =
                categories.stream()
                        .map(category -> AmenityResponse.builder()
                                .id(category.getId().toString())
                                .title(category.getTitle())
                                .items(
                                        amenityMap
                                                .getOrDefault(category.getId(), List.of())
                                                .stream()
                                                .map(item -> AmenityItemResponse.builder()
                                                        .id(item.getId().toString())
                                                        .title(item.getTitle())
                                                        .build())
                                                .toList()
                                )
                                .build()
                        )
                        .toList();

        log.info("[GET_PENDING_HOTEL_DETAIL] Pending hotel detail loaded successfully - hotelId: {}", hotelId);
        var response = hotelMapper.toPendingHotelDetailResponse(hotel, policies, amenityResponses, owner, questions);
        response.setRejectionReason(hotel.getRejectionReason());

        Map<String, String> signedUrls = resolveSignedUrlsBatch(hotel, "GET_PENDING_HOTEL_DETAIL");
        response.setBusinessLicenseUrl(getSignedUrlSafe(signedUrls, hotel.getBusinessLicenseFilePath()));
        response.setOperationLicenseUrl(getSignedUrlSafe(signedUrls, hotel.getOperationLicenseFilePath()));
        response.setOwnerIdentityFrontUrl(getSignedUrlSafe(signedUrls, hotel.getOwnerIdentityFrontPath()));
        response.setOwnerIdentityBackUrl(getSignedUrlSafe(signedUrls, hotel.getOwnerIdentityBackPath()));

        return response;
    }

    // ========== UPLOAD DOCUMENTS ==========
    @Override
    @Transactional
    public Hotel uploadHotelDocuments(
            UUID hotelId,
            UUID ownerId,
            MultipartFile businessLicense,
            MultipartFile operationLicense,
            MultipartFile ownerIdentityFront,
            MultipartFile ownerIdentityBack
    ) {
        log.info("[UPLOAD_HOTEL_DOCUMENTS_REQUESTED]");
        Hotel current = getById(hotelId);
        if (!current.getOwnerId().equals(ownerId)) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền cập nhật giấy tờ của khách sạn này.");
        }
        requireDirectLegalEdit(current);

        try {
            CompletableFuture<String> licenseFuture = CompletableFuture.supplyAsync(
                    () -> uploadDocumentSafe(businessLicense, "license", hotelId));
            CompletableFuture<String> operationFuture = CompletableFuture.supplyAsync(
                    () -> uploadDocumentSafe(operationLicense, "operation", hotelId));
            CompletableFuture<String> frontFuture = CompletableFuture.supplyAsync(
                    () -> uploadDocumentSafe(ownerIdentityFront, "id_front", hotelId));
            CompletableFuture<String> backFuture = CompletableFuture.supplyAsync(
                    () -> uploadDocumentSafe(ownerIdentityBack, "id_back", hotelId));

            CompletableFuture.allOf(licenseFuture, operationFuture, frontFuture, backFuture).join();
            // Storage runs before the row lock; status may have moved to APPROVED meanwhile, so reload under the lock.
            Hotel hotel = hotelRevision.touchCurrent(hotelId);
            requireDirectLegalEdit(hotel);

            String licensePath = licenseFuture.join();
            if (licensePath != null) {
                hotel.setBusinessLicenseFilePath(licensePath);
            }

            String operationPath = operationFuture.join();
            if (operationPath != null) {
                hotel.setOperationLicenseFilePath(operationPath);
            }

            String frontPath = frontFuture.join();
            if (frontPath != null) {
                hotel.setOwnerIdentityFrontPath(frontPath);
            }

            String backPath = backFuture.join();
            if (backPath != null) {
                hotel.setOwnerIdentityBackPath(backPath);
            }

            if (hotel.getApprovedStatus() == HotelApprovalStatus.REJECTED) {
                hotel.setApprovedStatus(HotelApprovalStatus.DRAFT);
                log.info("[UPLOAD_HOTEL_DOCUMENTS_DRAFT_RESTORED]");
            }

            hotel = hotelRepository.save(hotel);
            log.info("[UPLOAD_HOTEL_DOCUMENTS_METADATA_STAGED]");
            return hotel;
        } catch (LegalChangeReviewRequiredException | EntityNotFoundException domain) {
            throw domain;
        } catch (CompletionException ce) {
            Throwable cause = ce.getCause() != null ? ce.getCause() : ce;
            if(cause instanceof org.springframework.web.server.ResponseStatusException classified)throw classified;
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"Document upload unavailable");
        } catch (org.springframework.web.server.ResponseStatusException classified) {
            throw classified;
        } catch (Exception e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"Document upload unavailable");
        }
    }

    @Override
    public Hotel submitForApproval(UUID hotelId, UUID ownerId) {
        log.info("[SUBMIT_FOR_APPROVAL] Request to submit hotel for approval - hotelId: {}, ownerId: {}", hotelId, ownerId);
        Hotel hotel = getById(hotelId);

        if (!hotel.getOwnerId().equals(ownerId)) {
            throw new AccessDeniedException("Bạn không có quyền gửi duyệt khách sạn này.");
        }

        if (hotel.getApprovedStatus() != HotelApprovalStatus.DRAFT && hotel.getApprovedStatus() != HotelApprovalStatus.REJECTED) {
            throw new IllegalStateException("Chỉ có thể gửi duyệt khách sạn ở trạng thái bản nháp (DRAFT) hoặc bị từ chối (REJECTED).");
        }

        if (hotel.getBusinessLicenseFilePath() == null || hotel.getBusinessLicenseFilePath().isBlank()
                || hotel.getOwnerIdentityFrontPath() == null || hotel.getOwnerIdentityFrontPath().isBlank()
                || hotel.getOwnerIdentityBackPath() == null || hotel.getOwnerIdentityBackPath().isBlank()) {
            throw new IllegalArgumentException("Vui lòng tải lên đầy đủ giấy tờ xác thực (Giấy phép kinh doanh, CCCD 2 mặt) trước khi gửi duyệt.");
        }

        var thumbnail = mediaAssetRepository.findFirstByTargetIdAndTargetTypeAndIsThumbnailTrue(hotelId, MediaTargetType.HOTEL);
        if (thumbnail == null) {
            throw new IllegalArgumentException("Vui lòng tải lên ảnh thumbnail trước khi gửi duyệt.");
        }

        hotel.setApprovedStatus(HotelApprovalStatus.PENDING);
        hotel.setRejectionReason(null);
        hotel = hotelRepository.save(hotel);
        log.info("[SUBMIT_FOR_APPROVAL] Hotel submitted for approval successfully - hotelId: {}, ownerId: {}", hotelId, ownerId);
        return hotel;
    }

    @Override
    @Transactional
    public void deleteDraftHotel(UUID hotelId, UUID ownerId) {
        log.info("[DELETE_DRAFT_HOTEL] Request to delete draft hotel - hotelId: {}, ownerId: {}", hotelId, ownerId);
        Hotel hotel = accommodationTypes.lockHotel(hotelId);

        if (!hotel.getOwnerId().equals(ownerId)) {
            throw new AccessDeniedException("Bạn không có quyền xóa khách sạn này.");
        }

        if (hotel.getApprovedStatus() != HotelApprovalStatus.DRAFT) {
            throw new IllegalStateException("Chỉ có thể xóa khách sạn ở trạng thái bản nháp (DRAFT).");
        }

        if (hotelRepository.hasRoomTypes(hotelId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "Không thể xóa bản nháp khi khách sạn còn phòng.");
        }

        hotelAmenityRepository.deleteAllByCategoryHotelId(hotelId);
        hotelAmenityCategoryRepository.deleteAllByHotelId(hotelId);
        hotelPolicyRepository.deleteAllByHotelId(hotelId);
        questionRepository.deleteAllByHotelId(hotelId);

        var mediaList = mediaAssetRepository.findByTargetIdAndTargetType(hotelId, MediaTargetType.HOTEL);
        if (mediaList != null && !mediaList.isEmpty()) {
            mediaAssetRepository.deleteAll(mediaList);
        }

        hotelRepository.delete(hotel);
        log.info("[DELETE_DRAFT_HOTEL] Draft hotel deleted successfully - hotelId: {}", hotelId);
    }

    @Override
    public com.example.hotelservice.Hotel.dto.response.HotelVerificationDocumentsResponse getVerificationDocuments(
            UUID hotelId, UUID requesterId, boolean isAdmin
    ) {
        Hotel hotel = getById(hotelId);
        if (!isAdmin && !hotel.getOwnerId().equals(requesterId)) {
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền xem tài liệu của khách sạn này.");
        }

        Map<String, String> signedUrls = resolveSignedUrlsBatch(hotel, "GET_VERIFICATION_DOCS");

        return com.example.hotelservice.Hotel.dto.response.HotelVerificationDocumentsResponse.builder()
                .hotelId(hotel.getId())
                .approvedStatus(hotel.getApprovedStatus())
                .rejectionReason(hotel.getRejectionReason())
                .businessLicenseNumber(hotel.getBusinessLicenseNumber())
                .taxId(hotel.getTaxId())
                .operationLicenseNumber(hotel.getOperationLicenseNumber())
                .ownerIdentityNumber(hotel.getOwnerIdentityNumber())
                .businessLicenseUrl(getSignedUrlSafe(signedUrls, hotel.getBusinessLicenseFilePath()))
                .operationLicenseUrl(getSignedUrlSafe(signedUrls, hotel.getOperationLicenseFilePath()))
                .ownerIdentityFrontUrl(getSignedUrlSafe(signedUrls, hotel.getOwnerIdentityFrontPath()))
                .ownerIdentityBackUrl(getSignedUrlSafe(signedUrls, hotel.getOwnerIdentityBackPath()))
                .build();
    }

    // ========== ADMIN: APPROVE ==========
    @Override @Transactional
    public void approveHotel(UUID hotelId, long expectedRevision) {
        log.info("[APPROVE_HOTEL] Approving hotel - hotelId: {}", hotelId);
        Hotel hotel = accommodationTypes.lockHotel(hotelId);
        if (hotel.getRevision() != expectedRevision || hotel.getApprovedStatus() != HotelApprovalStatus.PENDING)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Thông tin đã thay đổi. Hãy tải lại trước khi duyệt.");
        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        hotel.setRejectionReason(null);
        hotel.setIsActive(true);
        log.info("[APPROVE_HOTEL] Hotel approved successfully - hotelId: {}", hotelId);
    }

    // ========== ADMIN: REJECT ==========
    @Override @Transactional
    public void rejectHotel(UUID hotelId, Long expectedRevision, String note) {
        log.info("[REJECT_HOTEL] Rejecting hotel - hotelId: {}", hotelId);
        String reason = RejectionReason.require(note);
        Hotel hotel = accommodationTypes.lockHotel(hotelId);
        if (expectedRevision == null)
            log.warn("[REJECT_HOTEL] Reject without revision accepted for legacy clients - hotelId: {}", hotelId);
        if (hotel.getApprovedStatus() != HotelApprovalStatus.PENDING
                || (expectedRevision != null && hotel.getRevision() != expectedRevision))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Thông tin đã thay đổi. Hãy tải lại trước khi từ chối.");
        hotel.setApprovedStatus(HotelApprovalStatus.REJECTED);
        hotel.setRejectionReason(reason);
        hotel.setIsActive(false);
        log.info("[REJECT_HOTEL] Hotel rejected successfully - hotelId: {}", hotelId);
    }

    // ========== ACTIVATE ==========
    @Override @Transactional
    public void activateHotel(UUID hotelId) {
        log.info("[ACTIVATE_HOTEL] Activating hotel - hotelId: {}", hotelId);
        Hotel hotel = getById(hotelId);
        if(hotel.getApprovedStatus() != HotelApprovalStatus.APPROVED) {
            throw new IllegalArgumentException("Chỉ có thể kích hoạt khách sạn đã được duyệt.");
        }
        hotel.setIsActive(true);
        log.info("[ACTIVATE_HOTEL] Hotel activated successfully - hotelId: {}", hotelId);
    }

    // ========== ADMIN DISABLE ==========
    @Override @Transactional
    public void deactivateHotel(UUID hotelId) {
        log.info("[DEACTIVATE_HOTEL] Deactivating hotel - hotelId: {}", hotelId);
        Hotel hotel = getById(hotelId);
        if(hotel.getApprovedStatus() != HotelApprovalStatus.APPROVED) {
            throw new IllegalArgumentException("Chỉ có thể kích hoạt khách sạn đã được duyệt.");
        }
        hotel.setIsActive(false);
        log.info("[DEACTIVATE_HOTEL] Hotel deactivated successfully - hotelId: {}", hotelId);
    }

    // ========== AMENITIES MANAGEMENT ==========
    @Override
    @Transactional
    public Hotel updateAmenities(UUID hotelId, List<AmenityRequest> amenityCategories, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.requireItems(amenityCategories,"amenityCategories");
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền cập nhật tiện ích của khách sạn này.");

        hotelAmenityRepository.deleteAllByCategoryHotelId(hotelId);
        hotelAmenityCategoryRepository.deleteAllByHotelId(hotelId);

        // Thêm amenities mới
        if (amenityCategories != null && !amenityCategories.isEmpty()) {
            amenityCategories.forEach(catReq -> {
                HotelAmenityCategory cat = HotelAmenityCategory.builder()
                        .hotelId(hotel.getId())
                        .title(catReq.getTitle())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                cat = hotelAmenityCategoryRepository.save(cat);

                if (catReq.getAmenities() != null && !catReq.getAmenities().isEmpty()) {
                    HotelAmenityCategory finalCat = cat;
                    catReq.getAmenities().forEach(itemReq -> {
                        HotelAmenity amenity = HotelAmenity.builder()
                                .category(finalCat)
                                .title(itemReq.getTitle())
                                .createdAt(Instant.now())
                                .build();
                        hotelAmenityRepository.save(amenity);
                    });
                }
            });
        }

        return hotel;
    }

    @Override
    @Transactional
    public Hotel addAmenityCategory(UUID hotelId, AmenityRequest amenityRequest, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.require(amenityRequest);
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền thêm tiện ích vào khách sạn này.");

        HotelAmenityCategory cat = HotelAmenityCategory.builder()
                .hotelId(hotel.getId())
                .title(amenityRequest.getTitle())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        cat = hotelAmenityCategoryRepository.save(cat);

        if (amenityRequest.getAmenities() != null && !amenityRequest.getAmenities().isEmpty()) {
            HotelAmenityCategory finalCat = cat;
            amenityRequest.getAmenities().forEach(itemReq -> {
                HotelAmenity amenity = HotelAmenity.builder()
                        .category(finalCat)
                        .title(itemReq.getTitle())
                        .createdAt(Instant.now())
                        .build();
                hotelAmenityRepository.save(amenity);
            });
        }

        return hotel;
    }

    @Override
    @Transactional
    public Hotel clearAmenities(UUID hotelId, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa tiện ích của khách sạn này.");

        hotelAmenityRepository.deleteAllByCategoryHotelId(hotelId);
        hotelAmenityCategoryRepository.deleteAllByHotelId(hotelId);

        return hotel;
    }

    @Override
    @Transactional
    public Hotel removeAmenityCategory(UUID hotelId, String categoryTitle, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa tiện ích của khách sạn này.");

        HotelAmenityCategory category = hotelAmenityCategoryRepository
                .findByHotelIdAndTitle(hotelId, categoryTitle)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Không tìm thấy danh mục tiện ích"
                ));

        // Xóa tất cả amenities trong category
        hotelAmenityRepository.deleteAllByCategory(category);
        // Xóa category
        hotelAmenityCategoryRepository.delete(category);

        return hotel;
    }

    // ========== POLICIES MANAGEMENT ==========
    @Override
    @Transactional
    public Hotel updatePolicies(UUID hotelId, List<PolicyRequest> policies, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.requireItems(policies,"policies");
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền cập nhật chính sách của khách sạn này.");

        hotelPolicyRepository.deleteAllByHotelId(hotelId);

        if (policies != null && !policies.isEmpty()) {
            policies.forEach(p -> {
                PolicyCategoryType categoryType = policyCategoryTypeRepository
                        .findByName(p.getCategory())
                        .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy loại chính sách"));
                
                HotelPolicy policy = HotelPolicy.builder()
                        .hotel(hotel)
                        .category(categoryType)
                        .content(p.getContent())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                hotelPolicyRepository.save(policy);
            });
        }

        return hotel;
    }

    @Override
    @Transactional
    public Hotel addPolicy(UUID hotelId, PolicyRequest policyRequest, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.require(policyRequest);
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền thêm chính sách cho khách sạn này.");

        PolicyCategoryType categoryType = policyCategoryTypeRepository
                .findByName(policyRequest.getCategory())
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy loại chính sách"));

        HotelPolicy policy = HotelPolicy.builder()
                .hotel(hotel)
                .category(categoryType)
                .content(policyRequest.getContent())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        hotelPolicyRepository.save(policy);

        return hotel;
    }

    @Override
    @Transactional
    public Hotel clearPolicies(UUID hotelId, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa chính sách của khách sạn này.");

        hotelPolicyRepository.deleteAllByHotelId(hotelId);

        return hotel;
    }

    @Override
    @Transactional
    public Hotel removePolicy(UUID hotelId, UUID policyId, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa chính sách của khách sạn này.");

        HotelPolicy policy = hotelPolicyRepository
                .findByIdAndHotelId(policyId, hotelId)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy chính sách"));

        hotelPolicyRepository.delete(policy);

        return hotel;
    }

    // ========== FAQs (Questions) MANAGEMENT ==========
    @Override
    @Transactional
    public Hotel updateQuestions(UUID hotelId, List<QuestionRequest> questions, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.requireItems(questions,"questions");
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền cập nhật câu hỏi của khách sạn này.");

        questionRepository.deleteAllByHotelId(hotelId);

        if (questions != null && !questions.isEmpty()) {
            questions.forEach(q -> {
                Question question = Question.builder()
                        .hotel(hotel)
                        .question(q.getQuestion())
                        .answer(q.getAnswer())
                        .createdAt(Instant.now())
                        .updatedAt(Instant.now())
                        .build();
                questionRepository.save(question);
            });
        }

        return hotel;
    }

    @Override
    @Transactional
    public Hotel addQuestion(UUID hotelId, QuestionRequest questionRequest, UUID ownerId) {
        com.example.hotelservice.validation.InputValidation.require(questionRequest);
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền thêm câu hỏi cho khách sạn này.");

        Question question = Question.builder()
                .hotel(hotel)
                .question(questionRequest.getQuestion())
                .answer(questionRequest.getAnswer())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        questionRepository.save(question);

        return hotel;
    }

    @Override
    @Transactional
    public Hotel clearQuestions(UUID hotelId, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa câu hỏi của khách sạn này.");

        questionRepository.deleteAllByHotelId(hotelId);

        return hotel;
    }

    @Override
    @Transactional
    public Hotel removeQuestion(UUID hotelId, UUID questionId, UUID ownerId) {
        Hotel hotel = hotelRevision.touch(hotelId);

        if (!hotel.getOwnerId().equals(ownerId))
            throw new SecurityException("Bạn không có quyền xóa câu hỏi của khách sạn này.");

        Question question = questionRepository
                .findByIdAndHotelId(questionId, hotelId)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy câu hỏi"));

        questionRepository.delete(question);

        return hotel;
    }

    private static boolean hasLegalFields(HotelUpdateRequest request) {
        return request.businessLicenseNumber() != null || request.taxId() != null
                || request.operationLicenseNumber() != null || request.ownerIdentityNumber() != null;
    }

    private static void requireDirectLegalEdit(Hotel hotel) {
        if (hotel.getApprovedStatus() == HotelApprovalStatus.APPROVED) throw new LegalChangeReviewRequiredException();
    }

    private HotelAddressDto resolveAddress(HotelAddressDto address) {
        if (address == null) throw new IllegalArgumentException("Cần cung cấp địa chỉ khách sạn.");
        Double lat = address.latitude(), lng = address.longitude();
        if (lat == null || lng == null || (lat == 0.0 && lng == 0.0))
            return new HotelAddressDto(address.street(), address.city(), address.country(), null, null, "UNKNOWN");
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180)
            throw new IllegalArgumentException("Tọa độ khách sạn không hợp lệ.");
        String source = address.coordinateSource();
        if (source == null) source = "OWNER_PROVIDED";
        if (!java.util.Set.of("OWNER_PROVIDED", "GEOCODED", "CITY_CENTROID", "LEGACY_UNVERIFIED", "UNKNOWN").contains(source))
            throw new IllegalArgumentException("Nguồn tọa độ không hợp lệ.");
        return new HotelAddressDto(address.street(), address.city(), address.country(), lat, lng, source);
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private String getFileExtension(String originalFilename) {
        if (originalFilename != null && originalFilename.contains(".")) {
            String ext = originalFilename.substring(originalFilename.lastIndexOf(".")).toLowerCase();
            ext = ext.replaceAll("[^a-z0-9.]", "");
            if (!ext.isBlank()) {
                return ext;
            }
        }
        return ".jpg";
    }

    private String uploadDocument(MultipartFile file, String docPrefix, UUID hotelId) throws IOException {
        if (file == null || file.isEmpty()) {
            return null;
        }
        String ext = getFileExtension(file.getOriginalFilename());
        String fileName = docPrefix + "_" + hotelId + ext;
        String mimeType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        return mediaClient.uploadPrivateDocument(fileName, mimeType, file.getBytes());
    }

    private String uploadDocumentSafe(MultipartFile file, String docPrefix, UUID hotelId) {
        try {
            return uploadDocument(file, docPrefix, hotelId);
        } catch (java.io.IOException e) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"Document input unavailable");
        }
    }

    private Map<String, String> resolveSignedUrlsBatch(Hotel hotel, String logPrefix) {
        List<String> paths = Stream.of(
                hotel.getBusinessLicenseFilePath(),
                hotel.getOperationLicenseFilePath(),
                hotel.getOwnerIdentityFrontPath(),
                hotel.getOwnerIdentityBackPath()
        ).filter(p -> p != null && !p.isBlank()).toList();

        if (paths.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<String,String> urls=mediaClient.getSignedUrls(paths,SIGNED_URL_EXPIRY_SECONDS);
        if(urls==null || !urls.keySet().equals(new java.util.HashSet<>(paths))
                || urls.values().stream().anyMatch(url->url==null || url.isBlank()))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"Document previews unavailable");
        return urls;
    }

    private String getSignedUrlSafe(Map<String, String> signedUrls, String filePath) {
        if (filePath == null || filePath.isBlank() || signedUrls == null) {
            return null;
        }
        return signedUrls.get(filePath);
    }
}
