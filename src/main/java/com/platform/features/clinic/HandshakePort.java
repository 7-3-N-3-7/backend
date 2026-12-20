package com.platform.features.clinic;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-slice read port exposing immutable GDPR consent snapshots without leaking
 * package-private clinic entities or repositories.
 */
public interface HandshakePort {

    record HandshakeSnapshot(
            UUID id,
            UUID clientUuid,
            UUID therapistUuid,
            String status,
            boolean currentlyValid,
            LocalDate historyStartDate,
            LocalDate historyEndDate,
            List<String> allowedBranches,
            List<String> customRestrictions,
            Map<String, List<String>> branchRestrictions
    ) {
        public HandshakeSnapshot {
            allowedBranches = allowedBranches == null ? List.of() : List.copyOf(allowedBranches);
            customRestrictions = customRestrictions == null ? List.of() : List.copyOf(customRestrictions);
            branchRestrictions = branchRestrictions == null ? Map.of() : Map.copyOf(branchRestrictions);
        }

        // Empty allowedBranches permits all branches; null/blank branch names default to "main".
        public boolean isBranchAllowed(String branchName) {
            if (allowedBranches.isEmpty()) {
                return true;
            }
            String effective = (branchName == null || branchName.isBlank()) ? "main" : branchName.trim();
            return allowedBranches.contains(effective);
        }

        public boolean hasCustomRestriction(String restrictionCode) {
            return customRestrictions.contains(restrictionCode)
                    || branchRestrictions.values().stream().anyMatch(list -> list.contains(restrictionCode));
        }

        // When branchRestrictions is non-empty, per-branch rules take full precedence over global customRestrictions.
        public boolean hasRestrictionForBranch(String branchName, String restrictionCode) {
            String effective = (branchName == null || branchName.isBlank()) ? "main" : branchName.trim();
            List<String> list = branchRestrictions.isEmpty()
                    ? customRestrictions
                    : branchRestrictions.getOrDefault(effective, List.of());
            return list.contains(restrictionCode);
        }
    }

    Optional<HandshakeSnapshot> findHandshake(UUID clientUuid, UUID therapistUuid);
}
