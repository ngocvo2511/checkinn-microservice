package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Amenity.dto.request.AmenityItemRequest;
import com.example.hotelservice.Amenity.dto.request.AmenityRequest;
import com.example.hotelservice.Amenity.entity.HotelAmenityCategory;
import com.example.hotelservice.Amenity.repository.HotelAmenityCategoryRepository;
import com.example.hotelservice.Amenity.repository.HotelAmenityRepository;
import com.example.hotelservice.City.repository.CityRepository;
import com.example.hotelservice.Hotel.dto.request.HotelUpdateRequest;
import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Hotel.repository.AccommodationTypeChangeRepository;
import com.example.hotelservice.Hotel.repository.HotelRepository;
import com.example.hotelservice.MediaAsset.entity.MediaAsset;
import com.example.hotelservice.MediaAsset.enums.MediaTargetType;
import com.example.hotelservice.MediaAsset.repository.MediaAssetRepository;
import com.example.hotelservice.MediaAsset.service.MediaClient;
import com.example.hotelservice.MediaAsset.service.MediaMutationService;
import com.example.hotelservice.Policy.dto.request.PolicyRequest;
import com.example.hotelservice.Policy.entity.HotelPolicy;
import com.example.hotelservice.Policy.entity.PolicyCategoryType;
import com.example.hotelservice.Policy.repository.HotelPolicyRepository;
import com.example.hotelservice.Policy.repository.PolicyCategoryTypeRepository;
import com.example.hotelservice.Question.dto.QuestionRequest;
import com.example.hotelservice.Question.entity.Question;
import com.example.hotelservice.Question.repository.QuestionRepository;
import com.example.hotelservice.Room.dto.request.CapacityDto;
import com.example.hotelservice.Room.dto.request.RoomTypeCreateRequest;
import com.example.hotelservice.Room.dto.request.RoomTypeUpdateRequest;
import com.example.hotelservice.Room.entity.RoomType;
import com.example.hotelservice.Room.repository.RoomTypeRepository;
import com.example.hotelservice.Room.service.RoomInventoryReviewService;
import com.example.hotelservice.Room.service.RoomTypeServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HotelApprovalIntegrityTest {
    private final UUID hotelId = UUID.randomUUID(), ownerId = UUID.randomUUID(), roomId = UUID.randomUUID(), mediaId = UUID.randomUUID();
    private Hotel hotel;
    private HotelRepository hotels;
    private HotelRevision revision;
    private HotelServiceImpl service;
    private HotelPolicyRepository policies;
    private QuestionRepository questions;
    private HotelAmenityCategoryRepository amenityCategories;
    private MediaClient mediaClient;
    private RoomTypeRepository rooms;
    private RoomTypeServiceImpl roomService;
    private MediaAssetRepository assets;
    private MediaMutationService media;

    @BeforeEach
    void setUp() {
        hotel = Hotel.builder().id(hotelId).ownerId(ownerId).revision(4).name("Synthetic hotel")
                .approvedStatus(HotelApprovalStatus.PENDING).isActive(false).businessLicenseNumber("BL-OLD").build();
        hotels = mock(HotelRepository.class);
        when(hotels.findById(hotelId)).thenReturn(Optional.of(hotel));
        when(hotels.findForUpdate(hotelId)).thenReturn(Optional.of(hotel));
        when(hotels.save(any())).thenAnswer(call -> call.getArgument(0));
        revision = mock(HotelRevision.class);
        when(revision.touch(hotelId)).thenAnswer(call -> { hotel.setRevision(hotel.getRevision() + 1); return hotel; });
        when(revision.touchCurrent(hotelId)).thenAnswer(call -> { hotel.setRevision(hotel.getRevision() + 1); return hotel; });

        policies = mock(HotelPolicyRepository.class);
        when(policies.findByIdAndHotelId(any(), any())).thenReturn(Optional.of(HotelPolicy.builder().id(UUID.randomUUID()).build()));
        var policyCategories = mock(PolicyCategoryTypeRepository.class);
        when(policyCategories.findByName(any())).thenReturn(Optional.of(PolicyCategoryType.builder().id(UUID.randomUUID()).name("Synthetic").build()));
        questions = mock(QuestionRepository.class);
        when(questions.findByIdAndHotelId(any(), any())).thenReturn(Optional.of(Question.builder().id(UUID.randomUUID()).build()));
        amenityCategories = mock(HotelAmenityCategoryRepository.class);
        when(amenityCategories.save(any())).thenAnswer(call -> call.getArgument(0));
        when(amenityCategories.findByHotelIdAndTitle(any(), any())).thenReturn(Optional.of(HotelAmenityCategory.builder().id(UUID.randomUUID()).build()));
        mediaClient = mock(MediaClient.class);
        when(mediaClient.uploadPrivateDocument(any(), any(), any())).thenReturn("synthetic-private-document.pdf");

        service = new HotelServiceImpl(new AccommodationTypeService(hotels, mock(AccommodationTypeChangeRepository.class)),
                mock(UserGrpcClient.class), mediaClient, hotels, policies, policyCategories, questions, amenityCategories,
                mock(HotelAmenityRepository.class), mock(CityRepository.class), new ObjectMapper(), mock(HotelMapper.class),
                mock(MediaAssetRepository.class), revision);

        rooms = mock(RoomTypeRepository.class);
        RoomType room = RoomType.builder().id(roomId).hotelId(hotelId).totalRooms(3).isActive(true).build();
        when(rooms.findHotelIdById(roomId)).thenReturn(Optional.of(hotelId));
        when(rooms.findByIdForUpdate(roomId)).thenReturn(Optional.of(room));
        when(rooms.save(any())).thenAnswer(call -> call.getArgument(0));
        roomService = new RoomTypeServiceImpl(rooms, hotels, new ObjectMapper(), mock(RoomInventoryReviewService.class), revision);

        assets = mock(MediaAssetRepository.class);
        var asset = MediaAsset.builder().id(mediaId).targetId(hotelId).targetType(MediaTargetType.HOTEL).url("https://example.invalid/a.png").sortOrder(0).build();
        var location = mock(MediaAssetRepository.Location.class);
        when(location.getTargetId()).thenReturn(hotelId);
        when(location.getTargetType()).thenReturn(MediaTargetType.HOTEL);
        when(location.getUrl()).thenReturn(asset.getUrl());
        when(assets.findLocationById(mediaId)).thenReturn(Optional.of(location));
        when(assets.findById(mediaId)).thenReturn(Optional.of(asset));
        when(assets.findByTargetIdAndTargetType(any(), any())).thenReturn(List.of(asset));
        when(assets.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        media = new MediaMutationService(assets, rooms, revision);
    }

    @AfterEach
    void clearSecurity() { SecurityContextHolder.clearContext(); }

    private void actAsOwner() {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("synthetic").header("alg", "HS256")
                .subject(ownerId.toString()).claim("role", "OWNER").build()));
        SecurityContextHolder.setContext(context);
    }

    private static PolicyRequest policy() { var p = new PolicyRequest(); p.setCategory("Synthetic"); p.setContent("Synthetic policy"); return p; }
    private static QuestionRequest question() { var q = new QuestionRequest(); q.setQuestion("Synthetic?"); q.setAnswer("Synthetic."); return q; }
    private static AmenityRequest amenity() {
        var item = new AmenityItemRequest(); item.setTitle("Synthetic item");
        var category = new AmenityRequest(); category.setTitle("Synthetic category"); category.setAmenities(List.of(item));
        return category;
    }
    private static HotelUpdateRequest update(Map<String, Object> fields) {
        return new ObjectMapper().convertValue(fields, HotelUpdateRequest.class);
    }

    static Stream<String> mutations() {
        return Stream.of("updateHotel", "uploadHotelDocuments",
                "updateAmenities", "addAmenityCategory", "clearAmenities", "removeAmenityCategory",
                "updatePolicies", "addPolicy", "clearPolicies", "removePolicy",
                "updateQuestions", "addQuestion", "clearQuestions", "removeQuestion",
                "createRoomType", "updateRoomType", "activateRoomType", "deactivateRoomType",
                "registerMedia", "selectThumbnail", "removeMedia");
    }

    private void run(String mutation) {
        Map<String, Consumer<HotelApprovalIntegrityTest>> calls = new java.util.HashMap<>();
        calls.put("updateHotel", t -> t.service.updateHotel(hotelId, update(Map.of("name", "Synthetic renamed")), ownerId));
        calls.put("uploadHotelDocuments", t -> t.service.uploadHotelDocuments(hotelId, ownerId,
                new MockMultipartFile("businessLicense", "synthetic.pdf", "application/pdf", new byte[]{1}), null, null, null));
        calls.put("updateAmenities", t -> t.service.updateAmenities(hotelId, List.of(amenity()), ownerId));
        calls.put("addAmenityCategory", t -> t.service.addAmenityCategory(hotelId, amenity(), ownerId));
        calls.put("clearAmenities", t -> t.service.clearAmenities(hotelId, ownerId));
        calls.put("removeAmenityCategory", t -> t.service.removeAmenityCategory(hotelId, "Synthetic category", ownerId));
        calls.put("updatePolicies", t -> t.service.updatePolicies(hotelId, List.of(policy()), ownerId));
        calls.put("addPolicy", t -> t.service.addPolicy(hotelId, policy(), ownerId));
        calls.put("clearPolicies", t -> t.service.clearPolicies(hotelId, ownerId));
        calls.put("removePolicy", t -> t.service.removePolicy(hotelId, UUID.randomUUID(), ownerId));
        calls.put("updateQuestions", t -> t.service.updateQuestions(hotelId, List.of(question()), ownerId));
        calls.put("addQuestion", t -> t.service.addQuestion(hotelId, question(), ownerId));
        calls.put("clearQuestions", t -> t.service.clearQuestions(hotelId, ownerId));
        calls.put("removeQuestion", t -> t.service.removeQuestion(hotelId, UUID.randomUUID(), ownerId));
        calls.put("createRoomType", t -> t.roomService.createRoomType(new RoomTypeCreateRequest(hotelId, "Synthetic room",
                BigDecimal.valueOf(100_000), new CapacityDto(2, 0, null, null, null, null), 2, List.of()), ownerId));
        calls.put("updateRoomType", t -> t.roomService.updateRoomType(roomId, new RoomTypeUpdateRequest(null, null, null, null, null, null, "Synthetic"), ownerId));
        calls.put("activateRoomType", t -> t.roomService.activateRoomType(roomId, ownerId));
        calls.put("deactivateRoomType", t -> t.roomService.deactivateRoomType(roomId, ownerId));
        calls.put("registerMedia", t -> { t.actAsOwner(); t.media.register(hotelId, MediaTargetType.HOTEL, "https://example.invalid/b.png", true, 1); });
        calls.put("selectThumbnail", t -> { t.actAsOwner(); t.media.selectThumbnail(mediaId); });
        calls.put("removeMedia", t -> { t.actAsOwner(); t.media.remove(mediaId, hotelId, MediaTargetType.HOTEL, "https://example.invalid/a.png"); });
        calls.get(mutation).accept(this);
    }

    @ParameterizedTest
    @MethodSource("mutations")
    void everyOwnerContentMutationBumpsTheRevisionSoAStaleApprovalConflicts(String mutation) {
        long loaded = hotel.getRevision();
        run(mutation);
        if (mutation.equals("uploadHotelDocuments")) verify(revision).touchCurrent(hotelId);
        else verify(revision, atLeastOnce()).touch(hotelId);
        assertThat(hotel.getRevision()).isGreaterThan(loaded);
        assertThatThrownBy(() -> service.approveHotel(hotelId, loaded))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.PENDING);
        assertThat(hotel.getIsActive()).isFalse();
    }

    @Test
    void roomMutationsLockTheHotelBeforeTheRoomRow() {
        roomService.updateRoomType(roomId, new RoomTypeUpdateRequest(null, null, null, null, null, null, "Synthetic"), ownerId);
        InOrder order = inOrder(revision, rooms);
        order.verify(revision).touch(hotelId);
        order.verify(rooms).findByIdForUpdate(roomId);
    }

    @Test
    void roomMutationByAnotherOwnerNeverLocksTheRoom() {
        assertThatThrownBy(() -> roomService.deactivateRoomType(roomId, UUID.randomUUID())).isInstanceOf(SecurityException.class);
        verify(rooms, never()).findByIdForUpdate(any());
    }

    @Test
    void documentUploadSeesAnApprovalCommittedAfterThePreCheck() {
        var entityManager = mock(EntityManager.class);
        doAnswer(call -> { hotel.setApprovedStatus(HotelApprovalStatus.APPROVED); return null; })
                .when(entityManager).refresh(hotel, LockModeType.PESSIMISTIC_WRITE);
        var realRevision = new HotelRevision(new AccommodationTypeService(hotels, mock(AccommodationTypeChangeRepository.class)), entityManager);
        var uploads = new HotelServiceImpl(new AccommodationTypeService(hotels, mock(AccommodationTypeChangeRepository.class)),
                mock(UserGrpcClient.class), mediaClient, hotels, policies, mock(PolicyCategoryTypeRepository.class), questions, amenityCategories,
                mock(HotelAmenityRepository.class), mock(CityRepository.class), new ObjectMapper(), mock(HotelMapper.class),
                mock(MediaAssetRepository.class), realRevision);
        assertThatThrownBy(() -> uploads.uploadHotelDocuments(hotelId, ownerId,
                new MockMultipartFile("businessLicense", "synthetic.pdf", "application/pdf", new byte[]{1}), null, null, null))
                .isInstanceOf(LegalChangeReviewRequiredException.class);
        assertThat(hotel.getBusinessLicenseFilePath()).isNull();
        InOrder order = inOrder(hotels, entityManager);
        order.verify(hotels).findForUpdate(hotelId);
        order.verify(entityManager).refresh(hotel, LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void touchLocksTheHotelRowThenForcesAVersionIncrement() {
        var entityManager = mock(EntityManager.class);
        var types = mock(AccommodationTypeService.class);
        when(types.lockHotel(hotelId)).thenReturn(hotel);
        assertThat(new HotelRevision(types, entityManager).touch(hotelId)).isSameAs(hotel);
        InOrder order = inOrder(types, entityManager);
        order.verify(types).lockHotel(hotelId);
        order.verify(entityManager).lock(hotel, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }

    // ----- reject guards -----

    @Test
    void rejectingAnApprovedHotelConflictsAndKeepsItLive() {
        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        hotel.setIsActive(true);
        assertThatThrownBy(() -> service.rejectHotel(hotelId, hotel.getRevision(), "Synthetic note"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.APPROVED);
        assertThat(hotel.getIsActive()).isTrue();
        assertThat(hotel.getRejectionReason()).isNull();
    }

    @Test
    void rejectingWithAStaleRevisionConflicts() {
        assertThatThrownBy(() -> service.rejectHotel(hotelId, hotel.getRevision() - 1, "Synthetic note"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.PENDING);
    }

    @Test
    void validRejectStoresTheReasonUnderTheHotelLock() {
        service.rejectHotel(hotelId, hotel.getRevision(), "Synthetic note");
        verify(hotels).findForUpdate(hotelId);
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.REJECTED);
        assertThat(hotel.getRejectionReason()).isEqualTo("Synthetic note");
        assertThat(hotel.getIsActive()).isFalse();
    }

    @Test
    void legacyRejectWithoutRevisionStillRequiresPending() {
        service.rejectHotel(hotelId, null, "Synthetic note");
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.REJECTED);

        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        hotel.setIsActive(true);
        assertThatThrownBy(() -> service.rejectHotel(hotelId, null, "Synthetic note")).isInstanceOf(ResponseStatusException.class);
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.APPROVED);
        assertThat(hotel.getIsActive()).isTrue();
    }

    static Stream<String> invalidReasons() {
        return Stream.of(null, "", "   ", "a".repeat(1001));
    }

    @ParameterizedTest
    @MethodSource("invalidReasons")
    void rejectingWithoutAValidReasonLeavesTheHotelUntouchedAndUnlocked(String note) {
        hotel.setRejectionReason("Earlier reason");
        assertThatThrownBy(() -> service.rejectHotel(hotelId, hotel.getRevision() - 1, note))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Cần lý do từ chối (1–1000 ký tự)");
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.PENDING);
        assertThat(hotel.getIsActive()).isFalse();
        assertThat(hotel.getRejectionReason()).isEqualTo("Earlier reason");
        verify(hotels, never()).findForUpdate(any());
    }

    @Test
    void rejectStoresTheTrimmedReason() {
        service.rejectHotel(hotelId, hotel.getRevision(), "  Ảnh giấy phép bị mờ  ");
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.REJECTED);
        assertThat(hotel.getRejectionReason()).isEqualTo("Ảnh giấy phép bị mờ");
    }

    // ----- legal field routing -----

    @ParameterizedTest
    @EnumSource(value = HotelApprovalStatus.class, names = {"DRAFT", "REJECTED", "PENDING"})
    void legalFieldsApplyDirectlyBeforeApproval(HotelApprovalStatus status) {
        hotel.setApprovedStatus(status);
        long loaded = hotel.getRevision();
        service.updateHotel(hotelId, update(Map.of("taxId", "TAX-NEW", "businessLicenseNumber", "BL-NEW")), ownerId);
        assertThat(hotel.getTaxId()).isEqualTo("TAX-NEW");
        assertThat(hotel.getBusinessLicenseNumber()).isEqualTo("BL-NEW");
        assertThat(hotel.getRevision()).isGreaterThan(loaded);
    }

    @ParameterizedTest
    @EnumSource(value = HotelApprovalStatus.class, names = {"DRAFT", "REJECTED", "PENDING"})
    void documentsApplyDirectlyBeforeApproval(HotelApprovalStatus status) {
        hotel.setApprovedStatus(status);
        service.uploadHotelDocuments(hotelId, ownerId, null, null,
                new MockMultipartFile("ownerIdentityFront", "front.png", "image/png", new byte[]{1}), null);
        assertThat(hotel.getOwnerIdentityFrontPath()).isEqualTo("synthetic-private-document.pdf");
    }

    @Test
    void mixedUpdateOfAnApprovedHotelIsRefusedAsAWhole() {
        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        hotel.setIsActive(true);
        assertThatThrownBy(() -> service.updateHotel(hotelId,
                update(Map.of("name", "Synthetic renamed", "taxId", "TAX-NEW", "policies", List.of(Map.of("category", "Synthetic", "content", "x")))), ownerId))
                .isInstanceOf(LegalChangeReviewRequiredException.class);
        assertThat(hotel.getName()).isEqualTo("Synthetic hotel");
        assertThat(hotel.getTaxId()).isNull();
        verify(policies, never()).deleteAllByHotelId(any());
        verify(hotels, never()).save(any());
    }

    @Test
    void nonLegalUpdateOfAnApprovedHotelStillApplies() {
        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        hotel.setIsActive(true);
        service.updateHotel(hotelId, update(Map.of("name", "Synthetic renamed")), ownerId);
        assertThat(hotel.getName()).isEqualTo("Synthetic renamed");
    }

    @Test
    void documentUploadForAnApprovedHotelIsRefusedBeforeStorage() {
        hotel.setApprovedStatus(HotelApprovalStatus.APPROVED);
        assertThatThrownBy(() -> service.uploadHotelDocuments(hotelId, ownerId,
                new MockMultipartFile("businessLicense", "synthetic.pdf", "application/pdf", new byte[]{1}), null, null, null))
                .isInstanceOf(LegalChangeReviewRequiredException.class);
        verifyNoInteractions(mediaClient);
        assertThat(hotel.getBusinessLicenseFilePath()).isNull();
    }

    @Test
    void documentUploadRacingWithApprovalIsRefusedUnderTheLock() {
        when(revision.touchCurrent(hotelId)).thenAnswer(call -> { hotel.setApprovedStatus(HotelApprovalStatus.APPROVED); return hotel; });
        assertThatThrownBy(() -> service.uploadHotelDocuments(hotelId, ownerId,
                new MockMultipartFile("businessLicense", "synthetic.pdf", "application/pdf", new byte[]{1}), null, null, null))
                .isInstanceOf(LegalChangeReviewRequiredException.class);
        assertThat(hotel.getBusinessLicenseFilePath()).isNull();
    }
}
