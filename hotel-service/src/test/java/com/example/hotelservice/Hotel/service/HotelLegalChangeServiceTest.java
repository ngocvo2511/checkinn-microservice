package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.entity.HotelLegalChangeRequest;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.enums.LegalChangeStatus;
import com.example.hotelservice.Hotel.repository.AccommodationTypeChangeRepository;
import com.example.hotelservice.Hotel.repository.HotelLegalChangeRequestRepository;
import com.example.hotelservice.Hotel.repository.HotelRepository;
import com.example.hotelservice.MediaAsset.service.MediaClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HotelLegalChangeServiceTest {
    private final UUID hotelId = UUID.randomUUID(), ownerId = UUID.randomUUID(), adminId = UUID.randomUUID();
    private Hotel hotel;
    private HotelRepository hotels;
    private HotelLegalChangeRequestRepository requests;
    private MediaClient mediaClient;
    private HotelLegalChangeService service;
    private jakarta.persistence.EntityManager entityManager;
    private final Map<UUID, HotelLegalChangeRequest> stored = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        hotel = Hotel.builder().id(hotelId).ownerId(ownerId).name("Synthetic hotel").revision(9)
                .approvedStatus(HotelApprovalStatus.APPROVED).isActive(true)
                .businessLicenseNumber("BL-OLD").taxId("TAX-OLD").businessLicenseFilePath("old-license.pdf").build();
        hotels = mock(HotelRepository.class);
        when(hotels.findById(hotelId)).thenReturn(Optional.of(hotel));
        when(hotels.findForUpdate(hotelId)).thenReturn(Optional.of(hotel));
        when(hotels.findAllById(any())).thenReturn(List.of(hotel));
        requests = mock(HotelLegalChangeRequestRepository.class);
        when(requests.saveAndFlush(any())).thenAnswer(call -> {
            HotelLegalChangeRequest r = call.getArgument(0);
            stored.put(r.getId(), r);
            return r;
        });
        when(requests.findByHotelIdAndStatus(eq(hotelId), eq(LegalChangeStatus.PENDING))).thenAnswer(call ->
                stored.values().stream().filter(r -> r.getStatus() == LegalChangeStatus.PENDING).findFirst());
        when(requests.hotelIdFor(any())).thenAnswer(call -> Optional.ofNullable(stored.get(call.<UUID>getArgument(0))).map(HotelLegalChangeRequest::getHotelId));
        when(requests.findForUpdate(any())).thenAnswer(call -> Optional.ofNullable(stored.get(call.<UUID>getArgument(0))));
        mediaClient = mock(MediaClient.class);
        when(mediaClient.uploadPrivateDocument(anyString(), anyString(), any())).thenAnswer(call -> "stored-" + call.getArgument(0));
        service = new HotelLegalChangeService(hotels, requests,
                new AccommodationTypeService(hotels, mock(AccommodationTypeChangeRepository.class)), mediaClient,
                mock(PlatformTransactionManager.class), entityManager = mock(jakarta.persistence.EntityManager.class));
    }

    private HotelLegalChangeService.View proposeTaxId(String taxId) {
        return service.propose(hotelId, ownerId, new HotelLegalChangeService.Fields(null, taxId, null, null), null);
    }

    @Test
    void ownerProposalKeepsTheApprovedValuesLiveAndQueuesTheRequest() {
        var view = proposeTaxId(" TAX-NEW ");
        assertThat(view.status()).isEqualTo(LegalChangeStatus.PENDING);
        assertThat(view.proposed().taxId()).isEqualTo("TAX-NEW");
        assertThat(view.current().taxId()).isEqualTo("TAX-OLD");
        assertThat(view.baseRevision()).isEqualTo(9);
        assertThat(hotel.getTaxId()).isEqualTo("TAX-OLD");
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.APPROVED);
        assertThat(hotel.getIsActive()).isTrue();
        verify(hotels).findForUpdate(hotelId);
    }

    @Test
    void proposedDocumentsAreStoredUnderTheRequestPrefixWithoutTouchingLivePaths() {
        var view = service.propose(hotelId, ownerId, new HotelLegalChangeService.Fields(null, null, null, null),
                new HotelLegalChangeService.Documents(new MockMultipartFile("businessLicense", "new.pdf", "application/pdf", new byte[]{1}), null, null, null));
        var request = stored.get(view.id());
        assertThat(request.getBusinessLicenseFilePath()).isEqualTo("stored-legal-changes_" + view.id() + "_license.pdf");
        assertThat(hotel.getBusinessLicenseFilePath()).isEqualTo("old-license.pdf");
    }

    @Test
    void proposalReloadsTheLockedHotelInsteadOfTrustingThePreCheckedInstance() {
        doAnswer(call -> { hotel.setApprovedStatus(HotelApprovalStatus.PENDING); return null; })
                .when(entityManager).refresh(hotel, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        assertThatThrownBy(() -> proposeTaxId("TAX-NEW"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(stored).isEmpty();
    }

    @Test
    void nonOwnerCannotProposeAndNothingIsUploaded() {
        assertThatThrownBy(() -> service.propose(hotelId, UUID.randomUUID(), new HotelLegalChangeService.Fields(null, "TAX-NEW", null, null),
                new HotelLegalChangeService.Documents(new MockMultipartFile("businessLicense", "new.pdf", "application/pdf", new byte[]{1}), null, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(mediaClient);
        assertThat(stored).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = HotelApprovalStatus.class, names = {"DRAFT", "PENDING", "REJECTED"})
    void unapprovedHotelsEditLegalDataDirectlyInstead(HotelApprovalStatus status) {
        hotel.setApprovedStatus(status);
        assertThatThrownBy(() -> proposeTaxId("TAX-NEW"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(stored).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "123456789012345678901234567890123456789012345678901"})
    void invalidValuesAreRejected(String value) {
        assertThatThrownBy(() -> proposeTaxId(value)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void emptyProposalIsRejected() {
        assertThatThrownBy(() -> service.propose(hotelId, ownerId, new HotelLegalChangeService.Fields(null, null, null, null),
                new HotelLegalChangeService.Documents(new MockMultipartFile("businessLicense", new byte[0]), null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void secondProposalSupersedesTheOpenOne() {
        var first = proposeTaxId("TAX-1");
        var second = proposeTaxId("TAX-2");
        assertThat(stored.get(first.id()).getStatus()).isEqualTo(LegalChangeStatus.SUPERSEDED);
        assertThat(stored.get(second.id()).getStatus()).isEqualTo(LegalChangeStatus.PENDING);
        assertThat(stored.values().stream().filter(r -> r.getStatus() == LegalChangeStatus.PENDING)).hasSize(1);
        var order = inOrder(requests);
        order.verify(requests).saveAndFlush(argThat(r -> r.getId().equals(first.id()) && r.getStatus() == LegalChangeStatus.SUPERSEDED));
        order.verify(requests).saveAndFlush(argThat(r -> r.getId().equals(second.id())));
    }

    @Test
    void approveAppliesExactlyTheProposedValuesAndPaths() {
        var view = service.propose(hotelId, ownerId, new HotelLegalChangeService.Fields("BL-NEW", null, null, null),
                new HotelLegalChangeService.Documents(new MockMultipartFile("businessLicense", "new.pdf", "application/pdf", new byte[]{1}), null, null, null));
        var decided = service.approve(view.id(), adminId, true);
        assertThat(decided.status()).isEqualTo(LegalChangeStatus.APPROVED);
        assertThat(hotel.getBusinessLicenseNumber()).isEqualTo("BL-NEW");
        assertThat(hotel.getBusinessLicenseFilePath()).isEqualTo(stored.get(view.id()).getBusinessLicenseFilePath());
        assertThat(hotel.getTaxId()).isEqualTo("TAX-OLD");
        assertThat(hotel.getApprovedStatus()).isEqualTo(HotelApprovalStatus.APPROVED);
        assertThat(hotel.getIsActive()).isTrue();
        assertThat(stored.get(view.id()).getDecidedBy()).isEqualTo(adminId);
        verify(mediaClient, never()).deleteByUrl(any());
    }

    @Test
    void approveLocksTheHotelBeforeTheRequest() {
        var view = proposeTaxId("TAX-NEW");
        clearInvocations(hotels, requests);
        service.approve(view.id(), adminId, true);
        var order = inOrder(hotels, requests);
        order.verify(hotels).findForUpdate(hotelId);
        order.verify(requests).findForUpdate(view.id());
    }

    @Test
    void approveRequiresTheHotelToStillBeApproved() {
        var view = proposeTaxId("TAX-NEW");
        hotel.setApprovedStatus(HotelApprovalStatus.PENDING);
        assertThatThrownBy(() -> service.approve(view.id(), adminId, true)).isInstanceOf(ResponseStatusException.class);
        assertThat(hotel.getTaxId()).isEqualTo("TAX-OLD");
        assertThat(stored.get(view.id()).getStatus()).isEqualTo(LegalChangeStatus.PENDING);
    }

    @Test
    void supersededRequestCannotBeApproved() {
        var first = proposeTaxId("TAX-1");
        proposeTaxId("TAX-2");
        assertThatThrownBy(() -> service.approve(first.id(), adminId, true))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(hotel.getTaxId()).isEqualTo("TAX-OLD");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void rejectRequiresAReason(String reason) {
        var view = proposeTaxId("TAX-NEW");
        assertThatThrownBy(() -> service.reject(view.id(), reason, adminId, true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(stored.get(view.id()).getStatus()).isEqualTo(LegalChangeStatus.PENDING);
    }

    @Test
    void rejectStoresTheReasonForTheOwnerAndChangesNothingOnTheHotel() {
        var view = proposeTaxId("TAX-NEW");
        var decided = service.reject(view.id(), " Synthetic reason ", adminId, true);
        assertThat(decided.status()).isEqualTo(LegalChangeStatus.REJECTED);
        assertThat(decided.reason()).isEqualTo("Synthetic reason");
        assertThat(hotel.getTaxId()).isEqualTo("TAX-OLD");
    }

    @Test
    void sameAdminRetryIsIdempotentButAnotherDecisionConflicts() {
        var view = proposeTaxId("TAX-NEW");
        service.approve(view.id(), adminId, true);
        assertThat(service.approve(view.id(), adminId, true).status()).isEqualTo(LegalChangeStatus.APPROVED);
        assertThatThrownBy(() -> service.reject(view.id(), "Synthetic reason", adminId, true)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void onlyAdminsDecideOrListTheQueue() {
        var view = proposeTaxId("TAX-NEW");
        assertThatThrownBy(() -> service.approve(view.id(), ownerId, false)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.reject(view.id(), "Synthetic reason", ownerId, false)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.pending(false)).isInstanceOf(AccessDeniedException.class);
        assertThat(stored.get(view.id()).getStatus()).isEqualTo(LegalChangeStatus.PENDING);
    }

    @Test
    void queueShowsCurrentAndProposedValuesWithSignedDocumentLinks() {
        var view = service.propose(hotelId, ownerId, new HotelLegalChangeService.Fields(null, "TAX-NEW", null, null),
                new HotelLegalChangeService.Documents(new MockMultipartFile("businessLicense", "new.pdf", "application/pdf", new byte[]{1}), null, null, null));
        String proposedPath = stored.get(view.id()).getBusinessLicenseFilePath();
        when(requests.findByStatusOrderByCreatedAtAsc(LegalChangeStatus.PENDING)).thenReturn(List.of(stored.get(view.id())));
        when(mediaClient.getSignedUrls(anyList(), anyInt())).thenReturn(Map.of(proposedPath, "https://signed.invalid/new", "old-license.pdf", "https://signed.invalid/old"));
        var queue = service.pending(true);
        assertThat(queue).singleElement().satisfies(item -> {
            assertThat(item.hotelName()).isEqualTo("Synthetic hotel");
            assertThat(item.current().taxId()).isEqualTo("TAX-OLD");
            assertThat(item.proposed().taxId()).isEqualTo("TAX-NEW");
            assertThat(item.proposedDocuments().businessLicenseUrl()).isEqualTo("https://signed.invalid/new");
            assertThat(item.currentDocuments().businessLicenseUrl()).isEqualTo("https://signed.invalid/old");
        });
    }

    @Test
    void historyIsOwnerOrAdminOnly() {
        when(requests.findByHotelIdOrderByCreatedAtDesc(hotelId)).thenReturn(List.of());
        assertThat(service.history(hotelId, ownerId, false)).isEmpty();
        assertThat(service.history(hotelId, adminId, true)).isEmpty();
        assertThatThrownBy(() -> service.history(hotelId, UUID.randomUUID(), false)).isInstanceOf(AccessDeniedException.class);
    }
}
