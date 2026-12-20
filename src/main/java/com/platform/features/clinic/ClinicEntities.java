package com.platform.features.clinic;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.platform.core.BaseDomainCore.Identifiable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Intentionally package-private JPA entities for the clinic slice (Information Hiding).
 * External slices must interact exclusively through ClinicDtos and public *Port snapshots.
 */
final class ClinicEntities {

    private ClinicEntities() {}

    @Entity(name = "ClientProfile")
    @Table(name = "client_profiles")
    static class ClientProfile implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @Column(name = "user_id", unique = true, nullable = false)
        private UUID userId;

        @Column(name = "full_name", nullable = false)
        private String fullName;

        @Column(name = "date_of_birth", nullable = false)
        private String dateOfBirth;

        @Column(name = "home_address", nullable = false)
        private String homeAddress;

        @Column(name = "postal_code", nullable = false)
        private String postalCode;

        @Column(name = "phone_number", nullable = false)
        private String phoneNumber;

        @Column
        private String email;

        public ClientProfile() {}

        public ClientProfile(UUID userId, String fullName, String dateOfBirth, String homeAddress, String postalCode, String phoneNumber, String email) {
            this.userId = userId;
            this.fullName = fullName;
            this.dateOfBirth = dateOfBirth;
            this.homeAddress = homeAddress;
            this.postalCode = postalCode;
            this.phoneNumber = phoneNumber;
            this.email = email;
        }

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public UUID getUserId() { return userId; }
        public void setUserId(UUID userId) { this.userId = userId; }

        public String getFullName() { return fullName; }
        public void setFullName(String fullName) { this.fullName = fullName; }

        public String getDateOfBirth() { return dateOfBirth; }
        public void setDateOfBirth(String dateOfBirth) { this.dateOfBirth = dateOfBirth; }

        public String getHomeAddress() { return homeAddress; }
        public void setHomeAddress(String homeAddress) { this.homeAddress = homeAddress; }

        public String getPostalCode() { return postalCode; }
        public void setPostalCode(String postalCode) { this.postalCode = postalCode; }

        public String getPhoneNumber() { return phoneNumber; }
        public void setPhoneNumber(String phoneNumber) { this.phoneNumber = phoneNumber; }

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }

    @Entity(name = "Organisation")
    @Table(name = "organisations")
    static class Organisation implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @Column(name = "cvr_number", unique = true, nullable = false, length = 20)
        private String cvrNumber;

        @Column(nullable = false)
        private String name;

        @Column(name = "address")
        private String address;

        @Column(name = "postal_code")
        private String postalCode;

        @Column(name = "phone_number")
        private String phoneNumber;

        @Column(name = "email")
        private String email;

        @Column(name = "video_meeting_url", length = 500)
        private String videoMeetingUrl;

        @Column(name = "iban", length = 64)
        private String iban;

        @Column(name = "currency", length = 10)
        private String currency = "DKK";

        public Organisation() {}

        public Organisation(String cvrNumber, String name) {
            this.cvrNumber = cvrNumber;
            this.name = name;
        }

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public String getCvrNumber() { return cvrNumber; }
        public void setCvrNumber(String cvrNumber) { this.cvrNumber = cvrNumber; }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public String getAddress() { return address; }
        public void setAddress(String address) { this.address = address; }

        public String getPostalCode() { return postalCode; }
        public void setPostalCode(String postalCode) { this.postalCode = postalCode; }

        public String getPhoneNumber() { return phoneNumber; }
        public void setPhoneNumber(String phoneNumber) { this.phoneNumber = phoneNumber; }

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }

        public String getVideoMeetingUrl() { return videoMeetingUrl; }
        public void setVideoMeetingUrl(String videoMeetingUrl) { this.videoMeetingUrl = videoMeetingUrl; }

        // @JsonIgnore prevents Jackson from treating Optional helper accessors as bean properties.
        @JsonIgnore
        public Optional<String> findVideoMeetingUrl() {
            return Optional.ofNullable(videoMeetingUrl).map(String::trim).filter(s -> !s.isEmpty());
        }

        public String getIban() { return iban; }
        public void setIban(String iban) { this.iban = iban; }

        @JsonIgnore
        public Optional<String> findIban() {
            return Optional.ofNullable(iban).map(String::trim).filter(s -> !s.isEmpty());
        }

        // Enforces valid ISO 4217 codes via java.util.Currency (throws IllegalArgumentException if invalid);
        // null/blank defaults to "DKK".
        public String getCurrency() {
            return Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .orElse("DKK");
        }

        public void setCurrency(String currency) {
            this.currency = Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(String::toUpperCase)
                    .map(c -> Currency.getInstance(c).getCurrencyCode())
                    .orElse("DKK");
        }

        public Currency resolveJavaCurrency() {
            return Currency.getInstance(getCurrency());
        }
    }

    @Entity(name = "ProviderProfile")
    @Table(name = "provider_profiles")
    static class ProviderProfile implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @Column(name = "user_uuid")
        private UUID userUuid;

        @Column(name = "display_name")
        private String displayName;

        @ManyToOne
        @JoinColumn(name = "organisation_id", nullable = true)
        private Organisation organisation;

        @Column(columnDefinition = "TEXT")
        private String biography;

        @Column(name = "working_hours_json", columnDefinition = "TEXT")
        private String workingHoursJson;

        @Column(name = "video_meeting_url", length = 500)
        private String videoMeetingUrl;

        @Column(name = "iban", length = 64)
        private String iban;

        @Column(name = "currency", length = 10)
        private String currency = "DKK";

        public ProviderProfile() {}

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public UUID getUserUuid() { return userUuid; }
        public void setUserUuid(UUID userUuid) { this.userUuid = userUuid; }

        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }

        public Organisation getOrganisation() { return organisation; }
        public void setOrganisation(Organisation organisation) { this.organisation = organisation; }

        @JsonIgnore
        public Optional<Organisation> findOrganisation() {
            return Optional.ofNullable(organisation);
        }

        public String getBiography() { return biography; }
        public void setBiography(String biography) { this.biography = biography; }

        public String getWorkingHoursJson() { return workingHoursJson; }
        public void setWorkingHoursJson(String workingHoursJson) { this.workingHoursJson = workingHoursJson; }

        public String getVideoMeetingUrl() { return videoMeetingUrl; }
        public void setVideoMeetingUrl(String videoMeetingUrl) { this.videoMeetingUrl = videoMeetingUrl; }

        @JsonIgnore
        public Optional<String> findVideoMeetingUrl() {
            return Optional.ofNullable(videoMeetingUrl).map(String::trim).filter(s -> !s.isEmpty());
        }

        public String getIban() { return iban; }
        public void setIban(String iban) { this.iban = iban; }

        @JsonIgnore
        public Optional<String> findIban() {
            return Optional.ofNullable(iban).map(String::trim).filter(s -> !s.isEmpty());
        }

        // Enforces valid ISO 4217 codes via java.util.Currency (throws IllegalArgumentException if invalid);
        // null/blank defaults to "DKK".
        public String getCurrency() {
            return Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .orElse("DKK");
        }

        public void setCurrency(String currency) {
            this.currency = Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(String::toUpperCase)
                    .map(c -> Currency.getInstance(c).getCurrencyCode())
                    .orElse("DKK");
        }

        public Currency resolveJavaCurrency() {
            return Currency.getInstance(getCurrency());
        }
    }

    @Entity(name = "Service")
    @Table(name = "services")
    static class Service implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @ManyToOne
        @JoinColumn(name = "provider_profile_id", nullable = true)
        private ProviderProfile provider;

        @ManyToOne
        @JoinColumn(name = "organisation_id", nullable = true)
        private Organisation organisation;

        private String name;

        @Column(columnDefinition = "TEXT")
        private String description;

        private Integer durationMinutes;
        private Double price;
        private String location;

        @Column(name = "currency", length = 10)
        private String currency = "DKK";

        @Column(name = "is_active")
        private Boolean isActive = true;

        public Service() {}

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public ProviderProfile getProvider() { return provider; }
        public void setProvider(ProviderProfile provider) { this.provider = provider; }

        @JsonIgnore
        public Optional<ProviderProfile> findProvider() {
            return Optional.ofNullable(provider);
        }

        public Organisation getOrganisation() { return organisation; }
        public void setOrganisation(Organisation organisation) { this.organisation = organisation; }

        @JsonIgnore
        public Optional<Organisation> findOrganisation() {
            return Optional.ofNullable(organisation);
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }

        public Integer getDurationMinutes() { return durationMinutes; }
        public void setDurationMinutes(Integer durationMinutes) { this.durationMinutes = durationMinutes; }

        public Double getPrice() { return price; }
        public void setPrice(Double price) { this.price = price; }

        public String getLocation() { return location; }
        public void setLocation(String location) { this.location = location; }

        public Boolean getIsActive() { return isActive != null ? isActive : true; }
        public void setIsActive(Boolean isActive) { this.isActive = isActive; }

        // Enforces valid ISO 4217 codes via java.util.Currency (throws IllegalArgumentException if invalid);
        // null/blank defaults to "DKK".
        public String getCurrency() {
            return Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .orElse("DKK");
        }

        public void setCurrency(String currency) {
            this.currency = Optional.ofNullable(currency)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(String::toUpperCase)
                    .map(c -> Currency.getInstance(c).getCurrencyCode())
                    .orElse("DKK");
        }

        public Currency resolveJavaCurrency() {
            return Currency.getInstance(getCurrency());
        }
    }

    @Entity(name = "ClientTherapistHandshake")
    @Table(name = "client_therapist_handshakes")
    static class ClientTherapistHandshake implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @Column(name = "client_uuid", nullable = false)
        private UUID clientUuid;

        @Column(name = "client_name")
        private String clientName;

        @Column(name = "therapist_uuid", nullable = false)
        private UUID therapistUuid;

        @Column(name = "therapist_name")
        private String therapistName;

        @Column(name = "organisation_name")
        private String organisationName;

        @Column(nullable = false)
        private String status;

        @Column(name = "granted_at")
        private LocalDateTime grantedAt;

        @Column(name = "revoked_at")
        private LocalDateTime revokedAt;

        @Column(name = "valid_from")
        private LocalDate validFrom;

        @Column(name = "valid_to")
        private LocalDate validTo;

        @Column(name = "history_start_date")
        private LocalDate historyStartDate;

        @Column(name = "history_end_date")
        private LocalDate historyEndDate;

        @Column(name = "allowed_branches", columnDefinition = "TEXT")
        private String allowedBranches;

        @Column(name = "custom_restrictions", columnDefinition = "TEXT")
        private String customRestrictions;

        @Column(name = "branch_restrictions", columnDefinition = "TEXT")
        private String branchRestrictions;

        public ClientTherapistHandshake() {}

        public ClientTherapistHandshake(UUID clientUuid, String clientName, UUID therapistUuid, String therapistName, String organisationName, String status) {
            this.clientUuid = clientUuid;
            this.clientName = clientName;
            this.therapistUuid = therapistUuid;
            this.therapistName = therapistName;
            this.organisationName = organisationName;
            this.status = status;
            if ("ACTIVE".equals(status)) {
                this.grantedAt = LocalDateTime.now();
            }
        }

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public UUID getClientUuid() { return clientUuid; }
        public void setClientUuid(UUID clientUuid) { this.clientUuid = clientUuid; }

        public String getClientName() { return clientName; }
        public void setClientName(String clientName) { this.clientName = clientName; }

        @JsonIgnore
        public Optional<String> findClientName() {
            return Optional.ofNullable(clientName).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        public UUID getTherapistUuid() { return therapistUuid; }
        public void setTherapistUuid(UUID therapistUuid) { this.therapistUuid = therapistUuid; }

        public String getTherapistName() { return therapistName; }
        public void setTherapistName(String therapistName) { this.therapistName = therapistName; }

        @JsonIgnore
        public Optional<String> findTherapistName() {
            return Optional.ofNullable(therapistName).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        public String getOrganisationName() { return organisationName; }
        public void setOrganisationName(String organisationName) { this.organisationName = organisationName; }

        @JsonIgnore
        public Optional<String> findOrganisationName() {
            return Optional.ofNullable(organisationName).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }

        public LocalDateTime getGrantedAt() { return grantedAt; }
        public void setGrantedAt(LocalDateTime grantedAt) { this.grantedAt = grantedAt; }

        @JsonIgnore
        public Optional<LocalDateTime> findGrantedAt() {
            return Optional.ofNullable(grantedAt);
        }

        public LocalDateTime getRevokedAt() { return revokedAt; }
        public void setRevokedAt(LocalDateTime revokedAt) { this.revokedAt = revokedAt; }

        @JsonIgnore
        public Optional<LocalDateTime> findRevokedAt() {
            return Optional.ofNullable(revokedAt);
        }

        public LocalDate getValidFrom() { return validFrom; }
        public void setValidFrom(LocalDate validFrom) { this.validFrom = validFrom; }

        @JsonIgnore
        public Optional<LocalDate> findValidFrom() {
            return Optional.ofNullable(validFrom);
        }

        public LocalDate getValidTo() { return validTo; }
        public void setValidTo(LocalDate validTo) { this.validTo = validTo; }

        @JsonIgnore
        public Optional<LocalDate> findValidTo() {
            return Optional.ofNullable(validTo);
        }

        public LocalDate getHistoryStartDate() { return historyStartDate; }
        public void setHistoryStartDate(LocalDate historyStartDate) { this.historyStartDate = historyStartDate; }

        @JsonIgnore
        public Optional<LocalDate> findHistoryStartDate() {
            return Optional.ofNullable(historyStartDate);
        }

        public LocalDate getHistoryEndDate() { return historyEndDate; }
        public void setHistoryEndDate(LocalDate historyEndDate) { this.historyEndDate = historyEndDate; }

        @JsonIgnore
        public Optional<LocalDate> findHistoryEndDate() {
            return Optional.ofNullable(historyEndDate);
        }

        public String getAllowedBranches() { return allowedBranches; }
        public void setAllowedBranches(String allowedBranches) { this.allowedBranches = allowedBranches; }

        @JsonIgnore
        public Optional<String> findAllowedBranches() {
            return Optional.ofNullable(allowedBranches).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        public String getCustomRestrictions() { return customRestrictions; }
        public void setCustomRestrictions(String customRestrictions) { this.customRestrictions = customRestrictions; }

        @JsonIgnore
        public Optional<String> findCustomRestrictions() {
            return Optional.ofNullable(customRestrictions).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        public String getBranchRestrictions() { return branchRestrictions; }
        public void setBranchRestrictions(String branchRestrictions) { this.branchRestrictions = branchRestrictions; }

        @JsonIgnore
        public Optional<String> findBranchRestrictions() {
            return Optional.ofNullable(branchRestrictions).map(String::trim).filter(Predicate.not(String::isEmpty));
        }

        // Parses custom "branch:CODE1,CODE2;..." restriction DSL. Note: branches referenced here are
        // implicitly unioned into getAllowedBranchesList(); an empty allowed list grants access to all branches.
        public Map<String, List<String>> getBranchRestrictionsMap() {
            return findBranchRestrictions()
                    .map(raw -> {
                        Map<String, List<String>> map = new LinkedHashMap<>();
                        for (String line : raw.split("[;\\r\\n]+")) {
                            String trimmedLine = line.trim();
                            int colonIdx = trimmedLine.indexOf(':');
                            if (colonIdx > 0) {
                                String branch = trimmedLine.substring(0, colonIdx).trim();
                                List<String> restrictions = Arrays.stream(trimmedLine.substring(colonIdx + 1).split(","))
                                        .map(String::trim)
                                        .filter(Predicate.not(String::isEmpty))
                                        .collect(Collectors.toList());
                                if (!restrictions.isEmpty()) {
                                    map.put(branch, restrictions);
                                }
                            }
                        }
                        return map;
                    })
                    .orElseGet(LinkedHashMap::new);
        }

        public List<String> getAllowedBranchesList() {
            Set<String> set = new LinkedHashSet<>();
            findAllowedBranches().ifPresent(raw ->
                    Arrays.stream(raw.split(","))
                            .map(String::trim)
                            .filter(Predicate.not(String::isEmpty))
                            .forEach(set::add)
            );
            set.addAll(getBranchRestrictionsMap().keySet());
            return new ArrayList<>(set);
        }

        public boolean isBranchAllowed(String branchName) {
            List<String> allowed = getAllowedBranchesList();
            if (allowed.isEmpty()) {
                return true;
            }
            String effectiveBranch = Optional.ofNullable(branchName)
                    .map(String::trim)
                    .filter(Predicate.not(String::isEmpty))
                    .orElse("main");
            return allowed.contains(effectiveBranch);
        }

        public List<String> getCustomRestrictionsList() {
            return findCustomRestrictions()
                    .map(raw -> Arrays.stream(raw.split(","))
                            .map(String::trim)
                            .filter(Predicate.not(String::isEmpty))
                            .collect(Collectors.toList()))
                    .orElseGet(List::of);
        }

        public List<String> getRestrictionsForBranch(String branchName) {
            return Optional.ofNullable(branchName)
                    .map(String::trim)
                    .filter(Predicate.not(String::isEmpty))
                    .map(effectiveBranch -> {
                        Map<String, List<String>> branchMap = getBranchRestrictionsMap();
                        return branchMap.isEmpty()
                                ? getCustomRestrictionsList()
                                : branchMap.getOrDefault(effectiveBranch, List.of());
                    })
                    .orElseGet(List::of);
        }

        public boolean hasRestrictionForBranch(String branchName, String restrictionCode) {
            return Optional.ofNullable(restrictionCode)
                    .map(String::trim)
                    .filter(Predicate.not(String::isEmpty))
                    .map(code -> getRestrictionsForBranch(branchName).contains(code))
                    .orElse(false);
        }

        public boolean hasCustomRestriction(String restrictionCode) {
            return Optional.ofNullable(restrictionCode)
                    .map(String::trim)
                    .filter(Predicate.not(String::isEmpty))
                    .map(code -> getCustomRestrictionsList().contains(code)
                            || getBranchRestrictionsMap().values().stream().anyMatch(list -> list.contains(code)))
                    .orElse(false);
        }

        // Consent is valid only when status == ACTIVE and today falls inclusively within [validFrom, validTo].
        // Historical commit bounds below are inclusive in the system default timezone; null bounds mean unbounded.
        public boolean isCurrentlyValid() {
            if (!"ACTIVE".equalsIgnoreCase(status)) {
                return false;
            }
            LocalDate today = LocalDate.now();
            return findValidFrom().map(from -> !today.isBefore(from)).orElse(true)
                    && findValidTo().map(to -> !today.isAfter(to)).orElse(true);
        }

        public boolean isCommitInHistoricalRange(Instant commitTime) {
            return Optional.ofNullable(commitTime)
                    .map(time -> time.atZone(ZoneId.systemDefault()).toLocalDate())
                    .map(commitDate -> findHistoryStartDate().map(start -> !commitDate.isBefore(start)).orElse(true)
                            && findHistoryEndDate().map(end -> !commitDate.isAfter(end)).orElse(true))
                    .orElse(true);
        }
    }
}
