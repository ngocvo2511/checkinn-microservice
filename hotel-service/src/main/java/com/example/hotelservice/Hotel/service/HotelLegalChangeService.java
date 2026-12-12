package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.entity.HotelLegalChangeRequest;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.enums.LegalChangeStatus;
import com.example.hotelservice.Hotel.repository.HotelLegalChangeRequestRepository;
import com.example.hotelservice.Hotel.repository.HotelRepository;
import com.example.hotelservice.MediaAsset.service.MediaClient;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Legal identity changes of APPROVED hotels: the owner proposes, an admin approves or rejects, the hotel stays live. */
@Service
@RequiredArgsConstructor
@Slf4j
public class HotelLegalChangeService {
    private static final int SIGNED_URL_EXPIRY_SECONDS = 300;
    private static final int MAX_VALUE_LENGTH = 50;
    private static final int MAX_REASON_LENGTH = 1000;

    private final HotelRepository hotels;
    private final HotelLegalChangeRequestRepository requests;
    private final AccommodationTypeService accommodationTypes;
    private final MediaClient mediaClient;
    private final PlatformTransactionManager transactionManager;
    private final jakarta.persistence.EntityManager entityManager;

    public record Fields(String businessLicenseNumber, String taxId, String operationLicenseNumber, String ownerIdentityNumber) {}
    public record Documents(MultipartFile businessLicense, MultipartFile operationLicense,
                            MultipartFile ownerIdentityFront, MultipartFile ownerIdentityBack) {}
    public record LegalValues(String businessLicenseNumber, String taxId, String operationLicenseNumber, String ownerIdentityNumber) {}
    public record DocumentLinks(String businessLicenseUrl, String operationLicenseUrl, String ownerIdentityFrontUrl, String ownerIdentityBackUrl) {}
    public record View(UUID id, UUID hotelId, String hotelName, LegalChangeStatus status, String reason, long baseRevision,
                       Instant createdAt, Instant decidedAt, LegalValues current, LegalValues proposed,
                       DocumentLinks currentDocuments, DocumentLinks proposedDocuments) {}
    private record Paths(String businessLicense, String operationLicense, String ownerIdentityFront, String ownerIdentityBack) {
        boolean any() { return Stream.of(businessLicense, operationLicense, ownerIdentityFront, ownerIdentityBack).anyMatch(Objects::nonNull); }
    }

    public View propose(UUID hotelId, UUID actor, Fields fields, Documents documents) {
        Fields values = normalize(fields == null ? new Fields(null, null, null, null) : fields);
        Documents files = documents == null ? new Documents(null, null, null, null) : documents;
        boolean anyValue = Stream.of(values.businessLicenseNumber(), values.taxId(), values.operationLicenseNumber(),
                values.ownerIdentityNumber()).anyMatch(Objects::nonNull);
        boolean anyFile = Stream.of(files.businessLicense(), files.operationLicense(), files.ownerIdentityFront(),
                files.ownerIdentityBack()).anyMatch(file -> file != null && !file.isEmpty());
        if (!anyValue && !anyFile) throw new IllegalArgumentException("Yêu cầu thay đổi cần ít nhất một thông tin hoặc giấy tờ mới.");

        Hotel hotel = hotels.findById(hotelId).orElseThrow(() -> new EntityNotFoundException("Không tìm thấy khách sạn"));
        requireOwner(hotel, actor);
        requireApproved(hotel);

        UUID requestId = UUID.randomUUID();
        // Storage calls finish before the hotel row lock is taken.
        Paths paths = upload(requestId, files);
        HotelLegalChangeRequest saved = transaction().execute(status -> {
            Hotel locked = lockCurrent(hotelId);
            requireOwner(locked, actor);
            requireApproved(locked);
            Instant now = Instant.now();
            requests.findByHotelIdAndStatus(hotelId, LegalChangeStatus.PENDING).ifPresent(open -> {
                open.setStatus(LegalChangeStatus.SUPERSEDED);
                open.setDecidedAt(now);
                // Flush before insert: the partial unique index allows one PENDING request per hotel.
                requests.saveAndFlush(open);
            });
            var request = new HotelLegalChangeRequest();
            request.setId(requestId);
            request.setHotelId(hotelId);
            request.setOwnerId(actor);
            request.setBusinessLicenseNumber(values.businessLicenseNumber());
            request.setTaxId(values.taxId());
            request.setOperationLicenseNumber(values.operationLicenseNumber());
            request.setOwnerIdentityNumber(values.ownerIdentityNumber());
            request.setBusinessLicenseFilePath(paths.businessLicense());
            request.setOperationLicenseFilePath(paths.operationLicense());
            request.setOwnerIdentityFrontPath(paths.ownerIdentityFront());
            request.setOwnerIdentityBackPath(paths.ownerIdentityBack());
            request.setStatus(LegalChangeStatus.PENDING);
            request.setBaseRevision(locked.getRevision());
            request.setCreatedAt(now);
            return requests.saveAndFlush(request);
        });
        log.info("[LEGAL_CHANGE_PROPOSED] hotelId: {}, requestId: {}", hotelId, requestId);
        return views(List.of(saved), false).getFirst();
    }

    public List<View> history(UUID hotelId, UUID actor, boolean isAdmin) {
        if (actor == null) throw new AccessDeniedException("Authentication required");
        Hotel hotel = hotels.findById(hotelId).orElseThrow(() -> new EntityNotFoundException("Không tìm thấy khách sạn"));
        if (!isAdmin) requireOwner(hotel, actor);
        return views(requests.findByHotelIdOrderByCreatedAtDesc(hotelId), true);
    }

    public List<View> pending(boolean isAdmin) {
        requireAdmin(isAdmin);
        return views(requests.findByStatusOrderByCreatedAtAsc(LegalChangeStatus.PENDING), true);
    }

    public View approve(UUID id, UUID actor, boolean isAdmin) {
        return decide(id, true, null, actor, isAdmin);
    }

    public View reject(UUID id, String reason, UUID actor, boolean isAdmin) {
        return decide(id, false, reason, actor, isAdmin);
    }

    private View decide(UUID id, boolean approve, String reason, UUID actor, boolean isAdmin) {
        requireAdmin(isAdmin);
        if (actor == null) throw new AccessDeniedException("Authentication required");
        String trimmedReason = reason == null ? null : reason.trim();
        if (!approve && (trimmedReason == null || trimmedReason.isEmpty() || trimmedReason.length() > MAX_REASON_LENGTH))
            throw new IllegalArgumentException("Cần lý do từ chối (1–1000 ký tự)");
        HotelLegalChangeRequest decided = transaction().execute(status -> {
            UUID hotelId = requests.hotelIdFor(id).orElseThrow(() -> new EntityNotFoundException("Không tìm thấy yêu cầu"));
            // Global order: hotel, then request.
            Hotel hotel = lockCurrent(hotelId);
            HotelLegalChangeRequest request = requests.findForUpdate(id)
                    .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy yêu cầu"));
            LegalChangeStatus target = approve ? LegalChangeStatus.APPROVED : LegalChangeStatus.REJECTED;
            if (request.getStatus() == target && actor.equals(request.getDecidedBy())) return request;
            if (request.getStatus() != LegalChangeStatus.PENDING) throw conflict();
            if (approve) {
                if (hotel.getApprovedStatus() != HotelApprovalStatus.APPROVED) throw conflict();
                apply(hotel, request);
            }
            request.setStatus(target);
            request.setReason(approve ? null : trimmedReason);
            request.setDecidedAt(Instant.now());
            request.setDecidedBy(actor);
            return request;
        });
        log.info("[LEGAL_CHANGE_DECIDED] requestId: {}, status: {}", id, decided.getStatus());
        return views(List.of(decided), false).getFirst();
    }

    /** Old document files stay in storage for audit; only the live paths switch. */
    private static void apply(Hotel hotel, HotelLegalChangeRequest request) {
        if (request.getBusinessLicenseNumber() != null) hotel.setBusinessLicenseNumber(request.getBusinessLicenseNumber());
        if (request.getTaxId() != null) hotel.setTaxId(request.getTaxId());
        if (request.getOperationLicenseNumber() != null) hotel.setOperationLicenseNumber(request.getOperationLicenseNumber());
        if (request.getOwnerIdentityNumber() != null) hotel.setOwnerIdentityNumber(request.getOwnerIdentityNumber());
        if (request.getBusinessLicenseFilePath() != null) hotel.setBusinessLicenseFilePath(request.getBusinessLicenseFilePath());
        if (request.getOperationLicenseFilePath() != null) hotel.setOperationLicenseFilePath(request.getOperationLicenseFilePath());
        if (request.getOwnerIdentityFrontPath() != null) hotel.setOwnerIdentityFrontPath(request.getOwnerIdentityFrontPath());
        if (request.getOwnerIdentityBackPath() != null) hotel.setOwnerIdentityBackPath(request.getOwnerIdentityBackPath());
    }

    private List<View> views(List<HotelLegalChangeRequest> list, boolean withDocuments) {
        if (list.isEmpty()) return List.of();
        Map<UUID, Hotel> byId = hotels.findAllById(list.stream().map(HotelLegalChangeRequest::getHotelId).distinct().toList())
                .stream().collect(Collectors.toMap(Hotel::getId, Function.identity()));
        Map<String, String> urls = withDocuments ? sign(list, byId) : Map.of();
        return list.stream().map(request -> {
            Hotel hotel = byId.get(request.getHotelId());
            LegalValues current = hotel == null ? null : new LegalValues(hotel.getBusinessLicenseNumber(), hotel.getTaxId(),
                    hotel.getOperationLicenseNumber(), hotel.getOwnerIdentityNumber());
            DocumentLinks currentDocuments = hotel == null || !withDocuments ? null : new DocumentLinks(
                    link(urls, hotel.getBusinessLicenseFilePath()), link(urls, hotel.getOperationLicenseFilePath()),
                    link(urls, hotel.getOwnerIdentityFrontPath()), link(urls, hotel.getOwnerIdentityBackPath()));
            DocumentLinks proposedDocuments = !withDocuments ? null : new DocumentLinks(
                    link(urls, request.getBusinessLicenseFilePath()), link(urls, request.getOperationLicenseFilePath()),
                    link(urls, request.getOwnerIdentityFrontPath()), link(urls, request.getOwnerIdentityBackPath()));
            return new View(request.getId(), request.getHotelId(), hotel == null ? null : hotel.getName(), request.getStatus(),
                    request.getReason(), request.getBaseRevision(), request.getCreatedAt(), request.getDecidedAt(), current,
                    new LegalValues(request.getBusinessLicenseNumber(), request.getTaxId(),
                            request.getOperationLicenseNumber(), request.getOwnerIdentityNumber()),
                    currentDocuments, proposedDocuments);
        }).toList();
    }

    private static String link(Map<String, String> urls, String path) {
        return path == null || path.isBlank() ? null : urls.get(path);
    }

    private Map<String, String> sign(List<HotelLegalChangeRequest> list, Map<UUID, Hotel> byId) {
        List<String> paths = Stream.concat(
                list.stream().flatMap(r -> Stream.of(r.getBusinessLicenseFilePath(), r.getOperationLicenseFilePath(),
                        r.getOwnerIdentityFrontPath(), r.getOwnerIdentityBackPath())),
                byId.values().stream().flatMap(h -> Stream.of(h.getBusinessLicenseFilePath(), h.getOperationLicenseFilePath(),
                        h.getOwnerIdentityFrontPath(), h.getOwnerIdentityBackPath())))
                .filter(p -> p != null && !p.isBlank()).distinct().toList();
        if (paths.isEmpty()) return Map.of();
        Map<String, String> urls = mediaClient.getSignedUrls(paths, SIGNED_URL_EXPIRY_SECONDS);
        if (urls == null || !urls.keySet().equals(new HashSet<>(paths))
                || urls.values().stream().anyMatch(url -> url == null || url.isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Document previews unavailable");
        return urls;
    }

    private Paths upload(UUID requestId, Documents files) {
        return new Paths(
                upload(files.businessLicense(), requestId, "license"),
                upload(files.operationLicense(), requestId, "operation"),
                upload(files.ownerIdentityFront(), requestId, "id_front"),
                upload(files.ownerIdentityBack(), requestId, "id_back"));
    }

    /** media-service flattens folders into the object name, so the request id is kept as a name prefix. */
    private String upload(MultipartFile file, UUID requestId, String kind) {
        if (file == null || file.isEmpty()) return null;
        String fileName = "legal-changes_" + requestId + "_" + kind + extension(file.getOriginalFilename());
        String mimeType = file.getContentType() != null ? file.getContentType() : "image/jpeg";
        try {
            return mediaClient.uploadPrivateDocument(fileName, mimeType, file.getBytes());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Document input unavailable");
        }
    }

    private static String extension(String originalFilename) {
        if (originalFilename != null && originalFilename.contains(".")) {
            String ext = originalFilename.substring(originalFilename.lastIndexOf('.')).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]", "");
            if (ext.length() > 1) return ext;
        }
        return ".jpg";
    }

    private static Fields normalize(Fields fields) {
        return new Fields(value(fields.businessLicenseNumber(), "businessLicenseNumber"), value(fields.taxId(), "taxId"),
                value(fields.operationLicenseNumber(), "operationLicenseNumber"), value(fields.ownerIdentityNumber(), "ownerIdentityNumber"));
    }

    private static String value(String raw, String field) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_VALUE_LENGTH)
            throw new IllegalArgumentException(field + " phải có 1–" + MAX_VALUE_LENGTH + " ký tự");
        return trimmed;
    }

    /** The hotel may already be managed from the pre-check (open-in-view); the locked select keeps that stale state. */
    private Hotel lockCurrent(UUID hotelId) {
        Hotel hotel = accommodationTypes.lockHotel(hotelId);
        entityManager.refresh(hotel, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return hotel;
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private static void requireOwner(Hotel hotel, UUID actor) {
        if (actor == null || !actor.equals(hotel.getOwnerId()))
            throw new AccessDeniedException("Bạn không có quyền thay đổi giấy tờ của khách sạn này.");
    }

    private static void requireApproved(Hotel hotel) {
        if (hotel.getApprovedStatus() != HotelApprovalStatus.APPROVED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Khách sạn chưa được duyệt: hãy cập nhật giấy tờ trực tiếp.");
    }

    private static void requireAdmin(boolean isAdmin) {
        if (!isAdmin) throw new AccessDeniedException("Cần quyền ADMIN");
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Yêu cầu đã thay đổi hoặc hết hiệu lực. Hãy tải lại để xem xét.");
    }
}
