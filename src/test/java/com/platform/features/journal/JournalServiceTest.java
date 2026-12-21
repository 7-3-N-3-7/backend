package com.platform.features.journal;

import com.platform.config.PlatformCacheService;
import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.appointment.AppointmentFeature.AppointmentPort;
import com.platform.features.clinic.HandshakePort;
import com.platform.features.clinic.HandshakePort.HandshakeSnapshot;
import com.platform.features.journal.JournalFeature.ClientJournalBundleDto;
import com.platform.features.journal.JournalFeature.CreateTherapistNoteRequestDto;
import com.platform.features.journal.JournalFeature.GitCommitDto;
import com.platform.features.journal.JournalFeature.JournalController;
import com.platform.features.journal.JournalFeature.JournalEntry;
import com.platform.features.journal.JournalFeature.JournalEntryDto;
import com.platform.features.journal.JournalFeature.JournalEntryRepository;
import com.platform.features.journal.JournalFeature.JournalGitService;
import com.platform.features.journal.JournalFeature.JournalService;
import com.platform.features.journal.JournalFeature.JournalSharingUpdateRequestDto;
import com.platform.features.journal.JournalFeature.TherapistClinicalNote;
import com.platform.features.journal.JournalFeature.TherapistClinicalNoteDto;
import com.platform.features.journal.JournalFeature.TherapistClinicalNoteRepository;
import com.platform.features.journal.JournalFeature.TherapistNote;
import com.platform.features.journal.JournalFeature.TherapistNoteDto;
import com.platform.features.journal.JournalFeature.TimelineEntryDto;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;

public class JournalServiceTest {

    @Test
    public void testJournalGitServiceAndControllerBundle() throws Exception {
        Path tempRepo = Files.createTempDirectory("jgit-test-repo");
        JournalGitService gitService = new JournalGitService();
        ReflectionTestUtils.setField(gitService, "repoPath", tempRepo.toString());
        gitService.init();

        JournalEntryRepository entryRepo = Mockito.mock(JournalEntryRepository.class);
        TherapistClinicalNoteRepository noteRepo = Mockito.mock(TherapistClinicalNoteRepository.class);
        Mockito.when(entryRepo.save(any(JournalEntry.class))).thenAnswer(i -> i.getArgument(0));
        Mockito.when(noteRepo.save(any(TherapistClinicalNote.class))).thenAnswer(i -> i.getArgument(0));

        JournalService journalService = new JournalService(entryRepo, gitService, noteRepo, new PlatformCacheService(), null, null);
        JournalController journalController = new JournalController(journalService);

        UUID clientUuid = UUID.randomUUID();
        Jwt clientJwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", clientUuid.toString())
                .claim("preferred_username", "anna_client")
                .claim("realm_access", Map.of("roles", List.of("client")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication clientAuth = Mockito.mock(Authentication.class);
        Mockito.when(clientAuth.getPrincipal()).thenReturn(clientJwt);

        JournalEntryDto dto = new JournalEntryDto(
                null,
                "Uge 38 Tanker",
                "Jeg har sovet bedre i denne uge.",
                8,
                true,
                null,
                null,
                null,
                "main"
        );

        JournalEntry savedEntity = journalService.createJournalEntry(dto, clientAuth);
        Assertions.assertNotNull(savedEntity.getGitCommitHash());
        ResponseEntity<JournalEntryDto> savedEntry = journalController.createJournalEntry(dto, clientAuth);
        Assertions.assertEquals(HttpStatus.OK, savedEntry.getStatusCode());
        Assertions.assertNotNull(savedEntry.getBody().gitCommitHash());

        // Test @PostMapping create(JournalEntryDto) using SecurityContextHolder
        SecurityContextHolder.getContext().setAuthentication(clientAuth);
        ResponseEntity<JournalEntryDto> createdViaBaseOverride = journalController.create(dto);
        Assertions.assertEquals(HttpStatus.OK, createdViaBaseOverride.getStatusCode());
        Assertions.assertEquals("Uge 38 Tanker", createdViaBaseOverride.getBody().getTitle());
        SecurityContextHolder.clearContext();

        // Therapist adds confidential note
        Jwt therapistJwt = Jwt.withTokenValue("therapist-token")
                .header("alg", "none")
                .claim("sub", UUID.randomUUID().toString())
                .claim("realm_access", Map.of("roles", List.of("therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication therapistAuth = Mockito.mock(Authentication.class);
        Mockito.when(therapistAuth.getPrincipal()).thenReturn(therapistJwt);

        CreateTherapistNoteRequestDto notePayload = new CreateTherapistNoteRequestDto(
                clientUuid.toString(),
                "Patient viser god fremgang i eksponeringsterapi.",
                null,
                "Dr. Maja Holm",
                "Nordic Mind Clinic",
                null
        );

        ResponseEntity<TherapistClinicalNoteDto> noteResp = journalController.createTherapistNote(notePayload, therapistAuth);
        Assertions.assertEquals(HttpStatus.OK, noteResp.getStatusCode());
        Assertions.assertNotNull(noteResp.getBody());

        // Verify commit history for Therapist vs Client (Client view strips INTERNAL_MEDICAL_NOTES)
        List<GitCommitDto> therapistHistory = journalController.getJournalCommitHistory(clientUuid, therapistAuth).getBody();
        List<GitCommitDto> clientHistory = journalController.getJournalCommitHistory(clientUuid, clientAuth).getBody();
        Assertions.assertFalse(therapistHistory.isEmpty());
        Assertions.assertTrue(therapistHistory.get(0).snapshot().contains("INTERNAL_MEDICAL_NOTES"));
        Assertions.assertNotNull(therapistHistory.get(0).commitHash());
        Assertions.assertNotNull(therapistHistory.get(0).fullHash());
        Assertions.assertNotNull(therapistHistory.get(0).branch());
        Assertions.assertNotNull(therapistHistory.get(0).message());
        Assertions.assertNotNull(therapistHistory.get(0).author());
        Assertions.assertNotNull(therapistHistory.get(0).timestamp());
        Assertions.assertFalse(clientHistory.get(0).snapshot().contains("INTERNAL_MEDICAL_NOTES"));

        // Verify bundle endpoint and TherapistClinicalNote model accessors
        TherapistClinicalNote noteModel = new TherapistClinicalNote();
        noteModel.setId(UUID.randomUUID());
        noteModel.setClientUuid(clientUuid);
        noteModel.setAuthorTherapistUuid(UUID.randomUUID());
        noteModel.setAuthorTherapistName("Dr. Holm");
        noteModel.setOrganisationName("Clinic");
        noteModel.setJournalEntryId(UUID.randomUUID());
        noteModel.setAppointmentId(UUID.randomUUID());
        noteModel.setConfidentialMarkdown("Confidential");
        noteModel.setGitCommitHash("abc12345");
        noteModel.setCreatedAt(LocalDateTime.now());
        Assertions.assertEquals("Dr. Holm", noteModel.getAuthorTherapistName());
        Assertions.assertEquals("Clinic", noteModel.getOrganisationName());
        Assertions.assertEquals("Confidential", noteModel.getConfidentialMarkdown());
        Assertions.assertEquals("abc12345", noteModel.getGitCommitHash());
        Assertions.assertNotNull(noteModel.getId());
        Assertions.assertNotNull(noteModel.getClientUuid());
        Assertions.assertNotNull(noteModel.getAuthorTherapistUuid());
        Assertions.assertNotNull(noteModel.getJournalEntryId());
        Assertions.assertNotNull(noteModel.getAppointmentId());
        Assertions.assertNotNull(noteModel.getCreatedAt());

        JournalEntry privateEntry = new JournalEntry("Privat", "Kun til mig", 6, LocalDateTime.now(), clientUuid);
        privateEntry.setSharedWithTherapists(false);
        Mockito.when(entryRepo.findByClientUuidOrderByTimestampDesc(clientUuid))
                .thenReturn(List.of(savedEntity, privateEntry));
        Mockito.when(noteRepo.findByClientUuidOrderByCreatedAtDesc(clientUuid))
                .thenReturn(List.of(noteModel));

        ClientJournalBundleDto therapistBundle = journalController.getClientJournalBundle(clientUuid, therapistAuth).getBody();
        Assertions.assertEquals(clientUuid, therapistBundle.clientUuid());
        Assertions.assertEquals(1, therapistBundle.entries().size());
        Assertions.assertEquals(1, therapistBundle.clinicalNotes().size());

        ClientJournalBundleDto clientBundle = journalController.getClientJournalBundle(clientUuid, clientAuth).getBody();
        Assertions.assertEquals(2, clientBundle.entries().size());

        // Re-init on existing repo and read
        gitService.init();
        Assertions.assertFalse(gitService.readJournalEntry(clientUuid.toString()).isEmpty());
        Assertions.assertTrue(gitService.readJournalEntry("non-existent-id").isEmpty());
        Assertions.assertTrue(gitService.getCommitHistory("non-existent-id", true, journalService::getJournalContent).isEmpty());
        Assertions.assertNotNull(gitService.getGit());

        // Test appointment privacy: appointment commits must NOT be exposed to therapists,
        // but journal entries referencing appointments MUST remain visible.
        gitService.commitJournalEntryWithHash(
                clientUuid.toString(),
                "## Aftale: Samtale 1\nTidspunkt: 10:00\nRefs-Appointment: #apt-123",
                "Aftale oprettet: Samtale 1",
                "Klinik Booking"
        );
        gitService.commitJournalEntryWithHash(
                clientUuid.toString(),
                "## Klient Refleksion\nRefs-Appointment: #apt-123\nJeg glæder mig til samtalen.",
                "Added journal entry: Klient Refleksion",
                "Anders Sand"
        );

        List<Map<String, String>> historyForClient = gitService.getCommitHistory(clientUuid.toString(), false, journalService::getJournalContent);
        List<Map<String, String>> historyForTherapist = gitService.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent);

        // Client sees both appointment commit and journal commit
        Assertions.assertTrue(historyForClient.stream().anyMatch(c -> c.get("message").contains("Aftale oprettet")));
        Assertions.assertTrue(historyForClient.stream().anyMatch(c -> c.get("message").contains("Added journal entry")));

        // Therapist must NEVER see the raw appointment commit
        Assertions.assertFalse(historyForTherapist.stream().anyMatch(c -> c.get("message").contains("Aftale oprettet")));
        // But therapist CAN see the client journal entry referencing the appointment
        Assertions.assertTrue(historyForTherapist.stream().anyMatch(c -> c.get("message").contains("Added journal entry")));

        // Test invalid UUID subject in parseUuidOrDefault with Keycloak THERAPIST role
        Jwt nonUuidSubJwt = Jwt.withTokenValue("non-uuid")
                .header("alg", "none")
                .claim("sub", "not-a-uuid")
                .claim("realm_access", Map.of("roles", List.of("THERAPIST")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication nonUuidAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonUuidAuth.getPrincipal()).thenReturn(nonUuidSubJwt);
        ResponseEntity<TherapistClinicalNoteDto> noteWithDefaultUuid = journalController.createTherapistNote(notePayload, nonUuidAuth);
        Assertions.assertEquals(HttpStatus.OK, noteWithDefaultUuid.getStatusCode());

        Jwt nonUuidClientJwt = Jwt.withTokenValue("non-uuid-client")
                .header("alg", "none")
                .claim("sub", "not-a-uuid")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication nonUuidClientAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonUuidClientAuth.getPrincipal()).thenReturn(nonUuidClientJwt);
        Assertions.assertNotNull(journalController.getClientJournalBundle(clientUuid, nonUuidClientAuth).getBody());

        // Test per-therapist sharing & individual entry sharing update (PATCH /{entryId}/sharing)
        UUID specificTherapistUuid = UUID.randomUUID();
        UUID otherTherapistUuid = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        savedEntity.setId(entryId);
        savedEntity.setSharedTherapistUuids(List.of(specificTherapistUuid));

        Assertions.assertTrue(savedEntity.isVisibleToTherapist(specificTherapistUuid));
        Assertions.assertFalse(savedEntity.isVisibleToTherapist(otherTherapistUuid));
        Assertions.assertFalse(privateEntry.isVisibleToTherapist(specificTherapistUuid));

        Mockito.when(entryRepo.findById(entryId)).thenReturn(Optional.of(savedEntity));
        List<String> sharedList = new ArrayList<>();
        sharedList.add(specificTherapistUuid.toString());
        sharedList.add("invalid-uuid");
        sharedList.add(null);
        sharedList.add("  ");
        ResponseEntity<JournalEntryDto> updatedSharing = journalController.updateJournalEntrySharing(
                entryId,
                new JournalSharingUpdateRequestDto(true, sharedList, null),
                clientAuth
        );
        Assertions.assertEquals(HttpStatus.OK, updatedSharing.getStatusCode());
        Assertions.assertEquals(List.of(specificTherapistUuid), updatedSharing.getBody().sharedTherapistUuids());

        // Make private via PATCH
        ResponseEntity<JournalEntryDto> madePrivate = journalController.updateJournalEntrySharing(
                entryId,
                new JournalSharingUpdateRequestDto(false, List.of(), null),
                clientAuth
        );
        Assertions.assertFalse(madePrivate.getBody().sharedWithTherapists());
        Assertions.assertTrue(madePrivate.getBody().sharedTherapistUuids().isEmpty());

        // Restore shared for bundle test
        savedEntity.setSharedWithTherapists(true);
        savedEntity.setSharedTherapistUuids(List.of());
        Assertions.assertThrows(
                DomainException.class,
                () -> journalController.updateJournalEntrySharing(UUID.randomUUID(), new JournalSharingUpdateRequestDto(false, null, null), clientAuth)
        );

        // Test JournalService 1-arg constructor and JournalController with null auth, 401/403 on createTherapistNote, blank payload, and timeline
        JournalEntryDto dtoWithSharedUuids = new JournalEntryDto(
                null,
                "Uge 38 Tanker",
                "Jeg har sovet bedre i denne uge.",
                8,
                true,
                List.of(specificTherapistUuid),
                null,
                null,
                "main"
        );
        JournalService oneArgJs = new JournalService(entryRepo);
        Assertions.assertNull(oneArgJs.toDto(null));
        JournalController twoArgJc = new JournalController( new JournalService(entryRepo, gitService, null, new PlatformCacheService(), null, null));
        Assertions.assertEquals(HttpStatus.OK, twoArgJc.createJournalEntry(dtoWithSharedUuids, null).getStatusCode());
        Assertions.assertEquals(HttpStatus.OK, twoArgJc.createJournalEntry(dtoWithSharedUuids, nonUuidClientAuth).getStatusCode());
        Assertions.assertThrows(DomainException.class, () -> twoArgJc.createTherapistNote(notePayload, null));
        Assertions.assertThrows(DomainException.class, () -> twoArgJc.createTherapistNote(notePayload, clientAuth));
        Assertions.assertEquals(HttpStatus.OK, twoArgJc.createTherapistNote(new CreateTherapistNoteRequestDto(null, null, null, null, null, null), therapistAuth).getStatusCode());
        Assertions.assertEquals(HttpStatus.OK, twoArgJc.createTherapistNote(notePayload, therapistAuth).getStatusCode());
        List<TimelineEntryDto> timeline = twoArgJc.getClientTimeline(clientUuid, therapistAuth).getBody();
        Assertions.assertNotNull(timeline);
        Assertions.assertEquals(clientUuid.toString(), timeline.get(0).id());
        Assertions.assertNotNull(timeline.get(0).content());
        Assertions.assertEquals(HttpStatus.OK, twoArgJc.getClientJournalBundle(clientUuid, null).getStatusCode());

        // Timeline error branch (500) when gitService is null
        JournalController nullGitCtrl = new JournalController(oneArgJs);
        Assertions.assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, nullGitCtrl.getClientTimeline(clientUuid, therapistAuth).getStatusCode());

        gitService.close();
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testJournalBranchesHandshakesAndModels() throws Exception {
        UUID therapistUuid = UUID.randomUUID();
        UUID clientUuid = UUID.randomUUID();

        // 1. JournalFeature.filterInternalNotes
        JournalService journalService = new JournalService(Mockito.mock(JournalEntryRepository.class));
        String mixedMarkdown = "## Client Journal Entry (2026-04-14T15:39:11Z)\nClient initial note\n\n"
                + "<!-- INTERNAL_MEDICAL_NOTES -->\n### Fortroligt Klinisk Notat (2026-04-14T16:12:48Z)\nSecret note 1\n\n"
                + "## Terapeutisk opfølgning (Delt med klient) (2026-04-14T20:42:08Z)\nAnders skal kunne se den her besked\n\n"
                + "<!-- INTERNAL_MEDICAL_NOTES -->\n### Fortroligt Klinisk Notat (2026-04-14T20:42:22Z)\nAnder skal IKKE kunne se den her besked\n";

        String clientVisibleMarkdown = journalService.getJournalContent(mixedMarkdown, false);
        Assertions.assertTrue(clientVisibleMarkdown.contains("Client initial note"));
        Assertions.assertTrue(clientVisibleMarkdown.contains("Anders skal kunne se den her besked"));
        Assertions.assertFalse(clientVisibleMarkdown.contains("Secret note 1"));
        Assertions.assertFalse(clientVisibleMarkdown.contains("Ander skal IKKE kunne se den her besked"));

        String therapistVisibleMarkdown = journalService.getJournalContent(mixedMarkdown, true);
        Assertions.assertTrue(therapistVisibleMarkdown.contains("Anders skal kunne se den her besked"));
        Assertions.assertTrue(therapistVisibleMarkdown.contains("Ander skal IKKE kunne se den her besked"));
        Assertions.assertEquals("", journalService.getJournalContent(null, true));
        Assertions.assertNull(journalService.toEntity(null));

        // 2. JournalEntry & TherapistNote & TherapistClinicalNote & JournalEntryDto models
        JournalEntry je = new JournalEntry();
        je.setId(UUID.randomUUID());
        je.setTitle("Title");
        je.setContent("Content");
        je.setMoodRating(5);
        je.setClientUuid(clientUuid);
        je.setGitCommitHash("hash1");
        je.setAppointmentId(UUID.randomUUID());
        ReflectionTestUtils.setField(je, "timestamp", null);
        ReflectionTestUtils.setField(je, "sharedWithTherapists", null);
        je.onCreate();
        Assertions.assertNotNull(je.getTimestamp());
        Assertions.assertTrue(je.getSharedWithTherapists());
        LocalDateTime customTs = LocalDateTime.now().minusDays(1);
        je.setTimestamp(customTs);
        Assertions.assertEquals(customTs, je.getTimestamp());
        Assertions.assertEquals("Title", je.getTitle());
        Assertions.assertEquals("Content", je.getContent());
        Assertions.assertEquals(5, je.getMoodRating());
        Assertions.assertEquals(clientUuid, je.getClientUuid());

        ReflectionTestUtils.setField(je, "sharedWithTherapists", null);
        Assertions.assertTrue(je.getSharedWithTherapists());

        je.setSharedTherapistUuids(null);
        Assertions.assertTrue(je.getSharedTherapistUuids().isEmpty());
        je.setSharedTherapistUuids(List.of());
        Assertions.assertTrue(je.getSharedTherapistUuids().isEmpty());

        ReflectionTestUtils.setField(je, "sharedTherapistUuidsCsv", " , " + therapistUuid + " , invalid-uuid ");
        Assertions.assertEquals(List.of(therapistUuid), je.getSharedTherapistUuids());
        Assertions.assertFalse(je.isVisibleToTherapist(null));
        Assertions.assertTrue(je.isVisibleToTherapist(therapistUuid));

        JournalEntry jePopulated = new JournalEntry("T", "C", 5, LocalDateTime.now(), clientUuid);
        jePopulated.setSharedWithTherapists(false);
        jePopulated.onCreate();
        ReflectionTestUtils.setField(jePopulated, "sharedTherapistUuidsCsv", "   ");
        Assertions.assertTrue(jePopulated.getSharedTherapistUuids().isEmpty());

        JournalEntry branchJe = new JournalEntry();
        branchJe.setGitBranch(null);
        Assertions.assertEquals("main", branchJe.getGitBranch());
        branchJe.setGitBranch("   ");
        Assertions.assertEquals("main", branchJe.getGitBranch());
        branchJe.setGitBranch(" branch-emdr ");
        Assertions.assertEquals("branch-emdr", branchJe.getGitBranch());
        ReflectionTestUtils.setField(branchJe, "gitBranch", null);
        Assertions.assertEquals("main", branchJe.getGitBranch());
        ReflectionTestUtils.setField(branchJe, "gitBranch", "   ");
        Assertions.assertEquals("main", branchJe.getGitBranch());

        JournalEntryDto branchDto = new JournalEntryDto(
                UUID.randomUUID(), "T", "C", 8, null, List.of(), clientUuid, UUID.randomUUID(), "   ", LocalDateTime.now(), "hash"
        );
        Assertions.assertTrue(branchDto.getSharedWithTherapists());
        Assertions.assertEquals("main", branchDto.getGitBranch());
        Assertions.assertNotNull(branchDto.getTimestamp());
        Assertions.assertEquals("hash", branchDto.getGitCommitHash());
        JournalEntryDto branchDtoFalse = new JournalEntryDto(
                null, "T", "C", 8, false, null, clientUuid, null, " branch-cbt "
        );
        Assertions.assertFalse(branchDtoFalse.getSharedWithTherapists());
        Assertions.assertEquals("branch-cbt", branchDtoFalse.getGitBranch());
        JournalEntryDto branchDtoNullBranch = new JournalEntryDto(
                null, "T", "C", 8, true, null, clientUuid, null, null
        );
        Assertions.assertEquals("main", branchDtoNullBranch.getGitBranch());

        TherapistNote tn = new TherapistNote(clientUuid, therapistUuid, "Note text");
        tn.onCreate();
        Assertions.assertNotNull(tn.getTimestamp());
        tn.onCreate();
        tn.setId(clientUuid);
        Assertions.assertEquals(clientUuid, tn.getId());
        Assertions.assertEquals(clientUuid, tn.getClientUuid());
        Assertions.assertEquals(therapistUuid, tn.getTherapistUuid());
        Assertions.assertEquals("Note text", tn.getNote());
        TherapistNote emptyTn = new TherapistNote();
        Assertions.assertNotNull(emptyTn);

        TherapistClinicalNote tcn = new TherapistClinicalNote(clientUuid, therapistUuid, "Dr. A", "Org", UUID.randomUUID(), "Markdown", "hash");
        tcn.onCreate();
        ReflectionTestUtils.setField(tcn, "createdAt", null);
        tcn.onCreate();
        Assertions.assertNotNull(tcn.getCreatedAt());

        // 3. JournalGitService branches
        Path tempGitDir = Files.createTempDirectory("jgit-branch-cov");
        JournalGitService jgit = new JournalGitService();
        ReflectionTestUtils.setField(jgit, "repoPath", tempGitDir.toString());
        jgit.init();
        jgit.commitJournalEntry(clientUuid.toString(), "Initial audit", "Audit commit");

        String[] filteredMessages = new String[]{
                "Aftale oprettet: 1",
                "Aftale ombooket: 2",
                "Aftale aflyst: 3",
                "Aftale: 4",
                "Appointment: 5",
                "Appointment created: 6",
                "Appointment updated: 7",
                "Appointment cancelled: 8"
        };
        for (String msg : filteredMessages) {
            jgit.commitJournalEntryWithHash(clientUuid.toString(), "Content", msg, "Normal Author");
        }
        List<Map<String, String>> thHist = jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent);
        List<Map<String, String>> thHistCached = jgit.getCommitHistory(clientUuid.toString(), true, null);
        Assertions.assertEquals(thHist, thHistCached);

        // Also test getCommitHistory with null contentFilter when uncached
        Map<String, List<Map<String, String>>> hCache = (Map<String, List<Map<String, String>>>) ReflectionTestUtils.getField(jgit, "historyCache");
        hCache.clear();
        jgit.getCommitHistory(clientUuid.toString(), false, null);

        // Date and branch filtering in getCommitHistory
        Assertions.assertEquals(thHist, jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent, null, null, null, null));
        Assertions.assertTrue(jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent, LocalDate.now().plusDays(5), null, null, null).isEmpty());
        Assertions.assertTrue(jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent, null, LocalDate.now().minusDays(5), null, null).isEmpty());
        Assertions.assertFalse(jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent, LocalDate.now().minusDays(2), null, null, null).isEmpty());
        Assertions.assertFalse(jgit.getCommitHistory(clientUuid.toString(), true, journalService::getJournalContent, null, LocalDate.now().plusDays(2), null, null).isEmpty());

        hCache.put("custom-patient:false", List.of(
                new HashMap<>(),
                Map.of("timestamp", "not-a-timestamp")
        ));
        Assertions.assertEquals(2, jgit.getCommitHistory("custom-patient", false, journalService::getJournalContent, LocalDate.now(), LocalDate.now(), null, null).size());

        // extractBranchFromMessage & multi-branch commit history
        Assertions.assertEquals("main", JournalGitService.extractBranchFromMessage(null));
        Assertions.assertEquals("main", JournalGitService.extractBranchFromMessage("Plain message"));
        Assertions.assertEquals("main", JournalGitService.extractBranchFromMessage("[Branch: no closing bracket"));
        Assertions.assertEquals("main", JournalGitService.extractBranchFromMessage("[Branch:] empty"));
        Assertions.assertEquals("main", JournalGitService.extractBranchFromMessage("[Branch:   ] blank"));
        Assertions.assertEquals("trauma", JournalGitService.extractBranchFromMessage("[Branch: trauma] Commit msg"));

        Path tempMultiBranchRepo = Files.createTempDirectory("jgit-multibranch");
        JournalGitService mbGit = new JournalGitService();
        ReflectionTestUtils.setField(mbGit, "repoPath", tempMultiBranchRepo.toString());
        mbGit.init();
        mbGit.commitJournalEntryWithHash(clientUuid.toString(), "Entry 1", "[Branch: already-tagged] Msg", null, null);
        mbGit.commitJournalEntryWithHash(clientUuid.toString(), "Entry 2", null, "Author", "   ");
        mbGit.commitJournalEntryWithHash(clientUuid.toString(), "Entry 3", "Untagged", "Author", "branch-2");
        List<Map<String, String>> mbFiltered = mbGit.getCommitHistory(
                clientUuid.toString(), true, journalService::getJournalContent, null, null, null, List.of("already-tagged")
        );
        Assertions.assertEquals(1, mbFiltered.size());
        List<Map<String, String>> mbEmptyList = mbGit.getCommitHistory(
                clientUuid.toString(), true, journalService::getJournalContent, null, null, null, List.of()
        );
        Assertions.assertEquals(3, mbEmptyList.size());
        mbGit.close();

        // readBlobAtCommit when path not found in commit
        var readBlobMethod = JournalGitService.class.getDeclaredMethod(
                "readBlobAtCommit",
                org.eclipse.jgit.lib.Repository.class,
                org.eclipse.jgit.revwalk.RevCommit.class,
                String.class
        );
        readBlobMethod.setAccessible(true);
        org.eclipse.jgit.lib.Repository repo = jgit.getGit().getRepository();
        org.eclipse.jgit.revwalk.RevCommit headCommit = jgit.getGit().log().setMaxCount(1).call().iterator().next();
        Assertions.assertEquals("", readBlobMethod.invoke(jgit, repo, headCommit, "missing-file.md"));

        // readJournalEntry & listBranches & branch-specific readJournalEntry & plain message with null branch
        jgit.commitJournalEntryWithHash(clientUuid.toString(), "Plain branch default", "Plain commit without tag", "Author", null);
        Assertions.assertTrue(jgit.readJournalEntry("missing-patient", "main").isEmpty());
        Assertions.assertTrue(jgit.listBranches().contains("main"));
        Assertions.assertFalse(jgit.readJournalEntry(clientUuid.toString(), "main").isEmpty());
        Assertions.assertTrue(jgit.readJournalEntry(clientUuid.toString(), "nonexistent-branch").isEmpty());

        jgit.close();
        ReflectionTestUtils.setField(jgit, "git", null);
        jgit.close();
        // getCommitHistory catch block when git is null
        hCache.clear();
        Assertions.assertTrue(jgit.getCommitHistory(clientUuid.toString(), true, null).isEmpty());
        Assertions.assertThrows(RuntimeException.class, () -> jgit.commitJournalEntryWithHash(clientUuid.toString(), "x", "y", "z"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> jgit.commitJournalEntryWithHash(clientUuid.toString(), "x", "y", "z", "../escape"));

        // init() and readJournalEntry() / listBranches() exception branches
        Path fileInsteadOfDir = Files.createTempFile("not-a-dir", ".txt");
        JournalGitService brokenGit = new JournalGitService();
        ReflectionTestUtils.setField(brokenGit, "repoPath", fileInsteadOfDir.toString());
        Assertions.assertThrows(RuntimeException.class, brokenGit::init);
        Assertions.assertThrows(RuntimeException.class, () -> brokenGit.readJournalEntry("bad-patient"));

        com.platform.core.GitBranchStorage failingStorage = Mockito.mock(com.platform.core.GitBranchStorage.class);
        Mockito.when(failingStorage.listBranches(any())).thenThrow(new java.io.IOException("list failed"));
        Mockito.when(failingStorage.readFileFromBranch(any(), any(), any())).thenThrow(new java.io.IOException("read branch failed"));
        Mockito.when(failingStorage.appendAndCommit(any(), any(), any(), any(), any(), any())).thenThrow(new java.io.IOException("commit failed"));
        JournalGitService failingStorageGit = new JournalGitService();
        ReflectionTestUtils.setField(failingStorageGit, "branchStorage", failingStorage);
        Assertions.assertThrows(RuntimeException.class, failingStorageGit::listBranches);
        Assertions.assertThrows(RuntimeException.class, () -> failingStorageGit.readJournalEntry("p", "main"));
        Assertions.assertThrows(RuntimeException.class, () -> failingStorageGit.commitJournalEntryWithHash("p", "c", "m", "a", "main"));

        // 4. JournalService with HandshakePort and AppointmentPort
        Path hsRepoDir = Files.createTempDirectory("jgit-hs-test");
        JournalGitService okGit = new JournalGitService();
        ReflectionTestUtils.setField(okGit, "repoPath", hsRepoDir.toString());
        okGit.init();

        JournalEntryRepository mockJeRepo = Mockito.mock(JournalEntryRepository.class);
        TherapistClinicalNoteRepository mockNoteRepo = Mockito.mock(TherapistClinicalNoteRepository.class);
        AppointmentPort mockAptPort = Mockito.mock(AppointmentPort.class);
        HandshakePort mockHsPort = Mockito.mock(HandshakePort.class);
        PlatformCacheService customCache = new PlatformCacheService();

        Mockito.when(mockJeRepo.save(any(JournalEntry.class))).thenAnswer(i -> {
            JournalEntry e = i.getArgument(0);
            if (e.getId() == null) e.setId(UUID.randomUUID());
            return e;
        });
        Mockito.when(mockNoteRepo.save(any(TherapistClinicalNote.class))).thenAnswer(i -> {
            TherapistClinicalNote n = i.getArgument(0);
            if (n.getId() == null) n.setId(UUID.randomUUID());
            return n;
        });

        UUID aptId = UUID.randomUUID();
        java.util.concurrent.atomic.AtomicReference<UUID> linkedJournalIdRef = new java.util.concurrent.atomic.AtomicReference<>();
        Mockito.doAnswer(inv -> {
            linkedJournalIdRef.set(inv.getArgument(1));
            return null;
        }).when(mockAptPort).linkJournalEntry(Mockito.eq(aptId), any());

        JournalService fullJs = new JournalService(mockJeRepo, okGit, mockNoteRepo, customCache, mockAptPort, mockHsPort);
        JournalController fullCtrl = new JournalController(fullJs);

        JournalEntryDto aptEntryDto = new JournalEntryDto(
                null, "Session Noter", "Gode refleksioner", 7, true, null, clientUuid, aptId, "main"
        );
        fullCtrl.createJournalEntry(aptEntryDto, null);
        Assertions.assertNotNull(linkedJournalIdRef.get());

        Jwt tJwt = Jwt.withTokenValue("t-tok")
                .header("alg", "none")
                .claim("sub", therapistUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("ROLE_THERAPIST")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication tAuth = Mockito.mock(Authentication.class);
        Mockito.when(tAuth.getPrincipal()).thenReturn(tJwt);

        CreateTherapistNoteRequestDto noteWithApt = new CreateTherapistNoteRequestDto(
                clientUuid.toString(),
                "Klinisk opfølgning",
                null,
                null,
                null,
                aptId.toString()
        );
        fullCtrl.createTherapistNote(noteWithApt, tAuth);

        HandshakeSnapshot hs = new HandshakeSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, "ACTIVE", true,
                LocalDate.now().minusDays(2), LocalDate.now().plusDays(2),
                List.of(), List.of(), Map.of()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hs));

        JournalEntry inRangeEntry = new JournalEntry("I dag", "Indhold", 7, LocalDateTime.now(), clientUuid);
        JournalEntry oldEntry = new JournalEntry("Gammel", "Indhold", 5, LocalDateTime.now().minusDays(10), clientUuid);
        JournalEntry futureEntry = new JournalEntry("Fremtid", "Indhold", 8, LocalDateTime.now().plusDays(10), clientUuid);
        Mockito.when(mockJeRepo.findByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(inRangeEntry, oldEntry, futureEntry));
        Mockito.when(mockJeRepo.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid)).thenCallRealMethod();
        Assertions.assertEquals(3, mockJeRepo.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid).size());

        ClientJournalBundleDto filteredBundle = fullCtrl.getClientJournalBundle(clientUuid, therapistUuid, tAuth).getBody();
        Assertions.assertEquals(1, filteredBundle.entries().size());
        Assertions.assertNotNull(filteredBundle.allowedBranches());
        Assertions.assertNotNull(filteredBundle.customRestrictions());
        Assertions.assertNotNull(filteredBundle.branchRestrictions());
        Assertions.assertEquals(Boolean.TRUE, filteredBundle.historyFilterActive());
        Assertions.assertFalse(fullCtrl.getJournalCommitHistory(clientUuid, therapistUuid, tAuth).getBody().isEmpty());

        // Exercise JournalAuditPort default adapter methods on JournalGitService
        String auditHash = okGit.recordAuditEntry(clientUuid.toString(), "Public audit entry", "Audit msg", "Dr. Jensen");
        Assertions.assertNotNull(auditHash);
        Assertions.assertFalse(okGit.readPublicAuditHistory(clientUuid.toString()).isEmpty());

        HandshakeSnapshot revokedHs = new HandshakeSnapshot(
                hs.id(), clientUuid, therapistUuid, "REVOKED", false,
                hs.historyStartDate(), hs.historyEndDate(),
                List.of(), List.of(), Map.of()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(revokedHs));
        Assertions.assertTrue(fullCtrl.getClientJournalBundle(clientUuid, therapistUuid, tAuth).getBody().entries().isEmpty());
        Assertions.assertTrue(fullCtrl.getJournalCommitHistory(clientUuid, therapistUuid, tAuth).getBody().isEmpty());

        // Failing git and edge cases in JournalService
        JournalGitService failingGit = Mockito.mock(JournalGitService.class);
        Mockito.when(failingGit.commitJournalEntryWithHash(any(), any(), any(), any(), any())).thenThrow(new RuntimeException("Git failure"));
        JournalService jsWithFailingGit = new JournalService(mockJeRepo, failingGit, mockNoteRepo, customCache, mockAptPort, mockHsPort);

        JournalEntryDto privateDto = new JournalEntryDto(
                null, null, "Already has Refs-Appointment", null, false, null, null, UUID.randomUUID(), "main"
        );
        Authentication nonJwtAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonJwtAuth.getPrincipal()).thenReturn("stringPrincipal");
        jsWithFailingGit.createJournalEntry(privateDto, nonJwtAuth);

        JournalEntry entryNoClient = new JournalEntry();
        UUID entryNoClientId = UUID.randomUUID();
        Mockito.when(mockJeRepo.findById(entryNoClientId)).thenReturn(Optional.of(entryNoClient));
        jsWithFailingGit.updateJournalEntrySharing(entryNoClientId, null);
        jsWithFailingGit.updateJournalEntrySharing(entryNoClientId, new JournalSharingUpdateRequestDto(null, List.of(), null));
        jsWithFailingGit.updateJournalEntrySharing(entryNoClientId, new JournalSharingUpdateRequestDto(null, null, "branch-custom"));
        jsWithFailingGit.updateJournalEntrySharing(entryNoClientId, new JournalSharingUpdateRequestDto(null, null, null));

        Assertions.assertNull(jsWithFailingGit.createTherapistNote(null, tAuth));
        Assertions.assertNull(jsWithFailingGit.createTherapistNote(new CreateTherapistNoteRequestDto("", "note", null, null, null, null), tAuth));
        Assertions.assertNull(jsWithFailingGit.createTherapistNote(new CreateTherapistNoteRequestDto(clientUuid.toString(), null, null, null, null, "  "), tAuth));
        Assertions.assertNull(jsWithFailingGit.createTherapistNote(new CreateTherapistNoteRequestDto(clientUuid.toString(), "   ", null, null, null, "  "), tAuth));
        Assertions.assertNotNull(jsWithFailingGit.createTherapistNote(new CreateTherapistNoteRequestDto(clientUuid.toString(), null, "note via content", null, null, "bad-uuid"), tAuth));

        JournalService jsNoNoteRepo = new JournalService(mockJeRepo, null, null, null, null, null);
        Assertions.assertNull(jsNoNoteRepo.createTherapistNote(new CreateTherapistNoteRequestDto(clientUuid.toString(), "note Refs-Appointment", null, null, null, null), tAuth));

        TherapistClinicalNoteRepository throwingNoteRepo = Mockito.mock(TherapistClinicalNoteRepository.class);
        Mockito.when(throwingNoteRepo.save(any())).thenThrow(new RuntimeException("DB fail"));
        JournalService jsThrowingNote = new JournalService(mockJeRepo, null, throwingNoteRepo, customCache, null, null);
        Assertions.assertNull(jsThrowingNote.createTherapistNote(
                new CreateTherapistNoteRequestDto(clientUuid.toString(), "note", null, null, null, UUID.randomUUID().toString()),
                tAuth
        ));

        TherapistClinicalNoteRepository okNoteRepo = Mockito.mock(TherapistClinicalNoteRepository.class);
        Mockito.when(okNoteRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        JournalService jsNoteNoAptRepo = new JournalService(mockJeRepo, null, okNoteRepo, customCache, null, null);
        Assertions.assertNotNull(jsNoteNoAptRepo.createTherapistNote(
                new CreateTherapistNoteRequestDto(clientUuid.toString(), "note Refs-Appointment", null, null, null, UUID.randomUUID().toString()),
                tAuth
        ));

        JournalEntry nullTsEntry = new JournalEntry("Null TS", "Body", 5, LocalDateTime.now(), clientUuid);
        ReflectionTestUtils.setField(nullTsEntry, "timestamp", null);
        Mockito.when(mockJeRepo.findByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(nullTsEntry));
        jsNoNoteRepo.getClientJournalBundle(clientUuid, clientUuid, tAuth);
        jsNoNoteRepo.getClientJournalBundle(clientUuid, null, nonJwtAuth);

        HandshakeSnapshot hsStartOnly = new HandshakeSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, "ACTIVE", true,
                LocalDate.now().minusDays(1), null, List.of(), List.of(), Map.of()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hsStartOnly));
        ClientJournalBundleDto bundleStartOnly = jsWithFailingGit.getClientJournalBundle(clientUuid, therapistUuid, null);
        Assertions.assertNotNull(bundleStartOnly.historyStartDate());
        Assertions.assertNull(bundleStartOnly.historyEndDate());

        HandshakeSnapshot hsEndOnly = new HandshakeSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, "ACTIVE", true,
                null, LocalDate.now().plusDays(1), List.of(), List.of(), Map.of()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hsEndOnly));
        ClientJournalBundleDto bundleEndOnly = jsWithFailingGit.getClientJournalBundle(clientUuid, therapistUuid, null);
        Assertions.assertNull(bundleEndOnly.historyStartDate());
        Assertions.assertNotNull(bundleEndOnly.historyEndDate());

        Authentication roleAuth = Mockito.mock(Authentication.class);
        Mockito.doReturn(List.of(new SimpleGrantedAuthority("ROLE_ROLE_THERAPIST"))).when(roleAuth).getAuthorities();
        Assertions.assertTrue(journalService.hasTherapistRole(roleAuth));

        Jwt invalidSubJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", "not-a-uuid")
                .claim("realm_access", Map.of("roles", "not-a-list"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication invalidSubAuth = Mockito.mock(Authentication.class);
        Mockito.when(invalidSubAuth.getPrincipal()).thenReturn(invalidSubJwt);
        Mockito.when(invalidSubAuth.getAuthorities()).thenReturn(null);
        Assertions.assertFalse(journalService.hasTherapistRole(invalidSubAuth));

        JournalEntryDto dtoNullSub = new JournalEntryDto(
                null, "Title", null, 7, true, null, null, UUID.randomUUID(), "main"
        );
        jsWithFailingGit.createJournalEntry(dtoNullSub, invalidSubAuth);

        JournalEntryRepository nullIdReturningJeRepo = Mockito.mock(JournalEntryRepository.class);
        Mockito.when(nullIdReturningJeRepo.save(any())).thenReturn(new JournalEntry());
        JournalService jsNullIdSave = new JournalService(
                nullIdReturningJeRepo, null, null, customCache, mockAptPort, null
        );
        jsNullIdSave.createJournalEntry(dtoNullSub, null);

        Jwt noSubJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("iss", "test")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication noSubAuth = Mockito.mock(Authentication.class);
        Mockito.when(noSubAuth.getPrincipal()).thenReturn(noSubJwt);
        Assertions.assertNull(journalService.extractCallerUuid(noSubAuth));

        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.empty());
        Assertions.assertTrue(jsWithFailingGit.getClientJournalBundle(clientUuid, therapistUuid, null).entries().isEmpty());
        Assertions.assertTrue(jsWithFailingGit.getJournalCommitHistory(clientUuid, therapistUuid, null).isEmpty());

        JournalService jsWithOkGit = new JournalService(mockJeRepo, okGit, okNoteRepo, customCache, null, null);
        jsWithOkGit.getJournalCommitHistory(clientUuid, clientUuid, tAuth);
        jsWithOkGit.getJournalCommitHistory(clientUuid, null, roleAuth);
        jsWithOkGit.getJournalCommitHistory(clientUuid, null, nonJwtAuth);

        JournalService jsNoAptRepo = new JournalService(mockJeRepo, null, null, customCache, null, mockHsPort);
        JournalEntryDto dtoWithApt = new JournalEntryDto(
                null, "T", "C", 7, true, null, clientUuid, UUID.randomUUID(), "main"
        );
        jsNoAptRepo.createJournalEntry(dtoWithApt, null);

        Assertions.assertThrows(DomainException.class, () -> jsNoAptRepo.createTherapistNote(null, null));
        Assertions.assertThrows(DomainException.class, () -> jsNoAptRepo.createTherapistNote(null, nonJwtAuth));

        HandshakeSnapshot hsBothDates = new HandshakeSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, "ACTIVE", true,
                LocalDate.now().minusDays(2), LocalDate.now().plusDays(2),
                List.of("main", "branch-open"),
                List.of(),
                Map.of("main", List.of("NO_MOOD_SCORES"), "branch-open", List.of("READ_ONLY_TIMELINE"))
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hsBothDates));

        JournalEntry eBefore = new JournalEntry("Before", "B", 5, LocalDateTime.now().minusDays(5), clientUuid);
        JournalEntry eIn = new JournalEntry("In", "I", 5, LocalDateTime.now(), clientUuid);
        JournalEntry eAfter = new JournalEntry("After", "A", 5, LocalDateTime.now().plusDays(5), clientUuid);
        JournalEntry openBranchEntry = new JournalEntry("Open", "Content", 9, LocalDateTime.now(), clientUuid);
        openBranchEntry.setSharedWithTherapists(true);
        openBranchEntry.setGitBranch("branch-open");
        Mockito.when(mockJeRepo.findByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(eBefore, eIn, eAfter, openBranchEntry));

        jsNoAptRepo.getClientJournalBundle(clientUuid, null, null);
        jsNoAptRepo.getClientJournalBundle(clientUuid, null, roleAuth);
        jsNoAptRepo.getClientJournalBundle(clientUuid, therapistUuid, tAuth);

        HandshakeSnapshot hsNoEnd = new HandshakeSnapshot(
                hsBothDates.id(), clientUuid, therapistUuid, "ACTIVE", true,
                LocalDate.now().minusDays(2), null,
                hsBothDates.allowedBranches(), hsBothDates.customRestrictions(), hsBothDates.branchRestrictions()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hsNoEnd));
        jsNoAptRepo.getClientJournalBundle(clientUuid, therapistUuid, tAuth);
        HandshakeSnapshot hsNoStart = new HandshakeSnapshot(
                hsBothDates.id(), clientUuid, therapistUuid, "ACTIVE", true,
                null, LocalDate.now().plusDays(2),
                hsBothDates.allowedBranches(), hsBothDates.customRestrictions(), hsBothDates.branchRestrictions()
        );
        Mockito.when(mockHsPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(hsNoStart));
        jsNoAptRepo.getClientJournalBundle(clientUuid, therapistUuid, tAuth);

        TherapistClinicalNote cnSample = new TherapistClinicalNote(clientUuid, therapistUuid, "Dr. T", "Org", UUID.randomUUID(), UUID.randomUUID(), "Md", "h1");
        cnSample.setId(UUID.randomUUID());
        TherapistClinicalNoteDto cnDto = TherapistClinicalNoteDto.fromEntity(cnSample);
        Assertions.assertEquals(cnSample.getId(), cnDto.id());

        TherapistNote tnSample = new TherapistNote(clientUuid, therapistUuid, "Note text");
        tnSample.setId(UUID.randomUUID());
        TherapistNoteDto tnDto = TherapistNoteDto.fromEntity(tnSample);
        Assertions.assertEquals(tnSample.getId(), tnDto.id());

        okGit.close();

        // Remaining JaCoCo branches:
        // 1. getCommitHistory null fullMessage, null authorIdent, plain commit msg, unclosed [Branch:
        Path spyRepo = Files.createTempDirectory("jgit-spy-repo");
        JournalGitService realGitSvc = new JournalGitService();
        ReflectionTestUtils.setField(realGitSvc, "repoPath", spyRepo.toString());
        realGitSvc.init();
        String patientSpyId = "patient-spy";
        realGitSvc.commitJournalEntry(patientSpyId, "Snapshot body", "[Branch: main] Initial commit");
        org.eclipse.jgit.api.Git realGit = realGitSvc.getGit();
        org.eclipse.jgit.revwalk.RevCommit realCommit = realGit.log().addPath(patientSpyId + ".md").call().iterator().next();

        org.eclipse.jgit.revwalk.RevCommit cNullMsg = Mockito.spy(realCommit);
        Mockito.doReturn(null).when(cNullMsg).getFullMessage();

        org.eclipse.jgit.revwalk.RevCommit cNullAuthorBooking = Mockito.spy(realCommit);
        Mockito.doReturn(null).when(cNullAuthorBooking).getAuthorIdent();
        Mockito.doReturn("aftale oprettet").when(cNullAuthorBooking).getFullMessage();

        org.eclipse.jgit.revwalk.RevCommit cPlainMsg = Mockito.spy(realCommit);
        Mockito.doReturn("plain commit message").when(cPlainMsg).getFullMessage();

        org.eclipse.jgit.revwalk.RevCommit cUnclosed = Mockito.spy(realCommit);
        Mockito.doReturn("[Branch:unclosed").when(cUnclosed).getFullMessage();

        JournalGitService spyGitSvc = new JournalGitService();
        ReflectionTestUtils.setField(spyGitSvc, "repoPath", spyRepo.toString());
        com.platform.core.GitBranchStorage mockBranchStorage = Mockito.mock(com.platform.core.GitBranchStorage.class);
        Mockito.when(mockBranchStorage.readBranchCommits(any(), Mockito.eq(patientSpyId + ".md"), any()))
                .thenReturn(List.of(
                        new com.platform.core.GitBranchStorage.BranchCommit("main", cNullMsg, "Snapshot body"),
                        new com.platform.core.GitBranchStorage.BranchCommit("main", cNullAuthorBooking, "Snapshot body"),
                        new com.platform.core.GitBranchStorage.BranchCommit("main", cPlainMsg, "Snapshot body"),
                        new com.platform.core.GitBranchStorage.BranchCommit("main", cUnclosed, "Snapshot body")
                ));
        ReflectionTestUtils.setField(spyGitSvc, "branchStorage", mockBranchStorage);
        ReflectionTestUtils.setField(spyGitSvc, "git", realGit);

        List<Map<String, String>> spyHistory = spyGitSvc.getCommitHistory(patientSpyId, true, null);
        Assertions.assertEquals(3, spyHistory.size());
        realGitSvc.close();

        // 3. createJournalEntry: save() returning null (L934) & saved with appointmentId != null when appointmentRepository == null (L934)
        JournalEntryRepository nullSaveRepo = Mockito.mock(JournalEntryRepository.class);
        Mockito.when(nullSaveRepo.save(any(JournalEntry.class))).thenReturn(null);
        JournalService nullSaveSvc = new JournalService(
                nullSaveRepo, null, null, Mockito.mock(PlatformCacheService.class), null, null
        );
        Assertions.assertNull(nullSaveSvc.createJournalEntry(
                new JournalEntryDto(null, "T", "C", 7, true, null, clientUuid, null, "main"), null));

        JournalService bareJeSvc = new JournalService(mockJeRepo);
        Assertions.assertNotNull(bareJeSvc.createJournalEntry(
                new JournalEntryDto(null, "T2", "C2", 7, true, null, clientUuid, UUID.randomUUID(), "main"), null));

        // 4. getClientJournalBundle: therapist viewing client with handshakeRepository == null -> activeHandshake == null & sharedWithTherapists = true (L1076)
        JournalService noHsTherapistSvc = new JournalService(mockJeRepo, null, null, customCache, null, null);
        ClientJournalBundleDto bundleNoHs = noHsTherapistSvc.getClientJournalBundle(clientUuid, therapistUuid, tAuth);
        Assertions.assertFalse(bundleNoHs.entries().isEmpty());

        // 5. getClientJournalBundle: shared entry on a branch disallowed by active handshake is filtered out (L1076 false arm)
        HandshakeSnapshot mainOnlyHs = new HandshakeSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, "ACTIVE", true,
                null, null, List.of("main"), List.of(), Map.of()
        );
        HandshakePort mainOnlyPort = Mockito.mock(HandshakePort.class);
        Mockito.when(mainOnlyPort.findHandshake(clientUuid, therapistUuid)).thenReturn(Optional.of(mainOnlyHs));
        JournalEntry blockedBranchEntry = new JournalEntry("Blocked", "Hidden branch", 6, LocalDateTime.now(), clientUuid);
        blockedBranchEntry.setSharedWithTherapists(true);
        blockedBranchEntry.setGitBranch("trauma");
        JournalEntryRepository blockedRepo = Mockito.mock(JournalEntryRepository.class);
        Mockito.when(blockedRepo.findByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(blockedBranchEntry));
        JournalService mainOnlySvc = new JournalService(blockedRepo, null, null, customCache, null, mainOnlyPort);
        ClientJournalBundleDto blockedBranchBundle = mainOnlySvc.getClientJournalBundle(clientUuid, therapistUuid, tAuth);
        Assertions.assertTrue(blockedBranchBundle.entries().isEmpty());
    }

    @Test
    public void testConcurrentGitCommitsAcrossMultipleClientsNoRaceOrCrossStaging() throws Exception {
        Path tempRepo = Files.createTempDirectory("jgit-concurrency-test");
        JournalGitService gitService = new JournalGitService();
        ReflectionTestUtils.setField(gitService, "repoPath", tempRepo.toString());
        gitService.init();

        String clientA = "client-a-" + UUID.randomUUID();
        String clientB = "client-b-" + UUID.randomUUID();
        int commitsPerClient = 8;
        int totalCommits = commitsPerClient * 2;

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(totalCommits);
        java.util.concurrent.CountDownLatch readyLatch = new java.util.concurrent.CountDownLatch(totalCommits);
        java.util.concurrent.CountDownLatch startGate = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<String>> futures = new ArrayList<>();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());

        try {
            for (int i = 0; i < totalCommits; i++) {
                final int idx = i;
                final boolean isClientA = (i % 2 == 0);
                final String patientId = isClientA ? clientA : clientB;
                final String marker = (isClientA ? "CLIENT_A_ENTRY_" : "CLIENT_B_ENTRY_") + (idx / 2);

                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    try {
                        startGate.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        return gitService.commitJournalEntryWithHash(
                                patientId,
                                "## " + marker + "\nIndhold for " + patientId + " #" + idx,
                                "Concurrent commit " + marker,
                                isClientA ? "Klient A" : "Klient B",
                                "main"
                        );
                    } catch (Throwable t) {
                        errors.add(t);
                        throw new RuntimeException(t);
                    }
                }));
            }

            Assertions.assertTrue(readyLatch.await(10, java.util.concurrent.TimeUnit.SECONDS));
            startGate.countDown();

            java.util.Set<String> hashes = new java.util.HashSet<>();
            for (java.util.concurrent.Future<String> future : futures) {
                String hash = future.get(30, java.util.concurrent.TimeUnit.SECONDS);
                Assertions.assertNotNull(hash);
                Assertions.assertEquals(8, hash.length());
                hashes.add(hash);
            }

            Assertions.assertTrue(errors.isEmpty(), "Expected 0 concurrency errors, got: " + errors);
            Assertions.assertEquals(totalCommits, hashes.size(), "All 16 concurrent commits must have distinct SHA-1 prefixes");

            String contentA = gitService.readJournalEntry(clientA);
            String contentB = gitService.readJournalEntry(clientB);
            for (int n = 0; n < commitsPerClient; n++) {
                Assertions.assertTrue(contentA.contains("CLIENT_A_ENTRY_" + n), "Missing entry " + n + " for client A");
                Assertions.assertFalse(contentA.contains("CLIENT_B_ENTRY_" + n), "Cross-contamination in client A file");
                Assertions.assertTrue(contentB.contains("CLIENT_B_ENTRY_" + n), "Missing entry " + n + " for client B");
                Assertions.assertFalse(contentB.contains("CLIENT_A_ENTRY_" + n), "Cross-contamination in client B file");
            }

            List<Map<String, String>> histA = gitService.getCommitHistory(clientA, false, JournalFeature::filterInternalNotes);
            List<Map<String, String>> histB = gitService.getCommitHistory(clientB, false, JournalFeature::filterInternalNotes);
            Assertions.assertEquals(commitsPerClient, histA.size());
            Assertions.assertEquals(commitsPerClient, histB.size());
            Assertions.assertTrue(histA.stream().allMatch(c -> c.get("message").contains("CLIENT_A_ENTRY_")));
            Assertions.assertTrue(histB.stream().allMatch(c -> c.get("message").contains("CLIENT_B_ENTRY_")));
        } finally {
            executor.shutdownNow();
            gitService.close();
        }
    }

    @Test
    public void testInternalNotesFilterResistsCommentCloseAndHeadingInjection() throws Exception {
        Assertions.assertEquals("", JournalFeature.sanitizeInternalNoteText(null));

        Path tempRepo = Files.createTempDirectory("jgit-injection-test");
        JournalGitService gitService = new JournalGitService();
        ReflectionTestUtils.setField(gitService, "repoPath", tempRepo.toString());
        gitService.init();

        try {
            JournalEntryRepository entryRepo = Mockito.mock(JournalEntryRepository.class);
            TherapistClinicalNoteRepository noteRepo = Mockito.mock(TherapistClinicalNoteRepository.class);
            Mockito.when(entryRepo.save(any(JournalEntry.class))).thenAnswer(i -> i.getArgument(0));
            Mockito.when(noteRepo.save(any(TherapistClinicalNote.class))).thenAnswer(i -> i.getArgument(0));

            JournalService journalService = new JournalService(
                    entryRepo, gitService, noteRepo, new PlatformCacheService(), null, null
            );

            UUID clientUuid = UUID.randomUUID();
            UUID therapistUuid = UUID.randomUUID();

            Jwt clientJwt = Jwt.withTokenValue("c-tok")
                    .header("alg", "none")
                    .claim("sub", clientUuid.toString())
                    .claim("preferred_username", "klient_test")
                    .claim("realm_access", Map.of("roles", List.of("client")))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
            Authentication clientAuth = Mockito.mock(Authentication.class);
            Mockito.when(clientAuth.getPrincipal()).thenReturn(clientJwt);

            Jwt therapistJwt = Jwt.withTokenValue("t-tok")
                    .header("alg", "none")
                    .claim("sub", therapistUuid.toString())
                    .claim("realm_access", Map.of("roles", List.of("therapist")))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
            Authentication therapistAuth = Mockito.mock(Authentication.class);
            Mockito.when(therapistAuth.getPrincipal()).thenReturn(therapistJwt);

            // 1. Client writes legitimate entry
            journalService.createJournalEntry(
                    new JournalEntryDto(null, "Klient Refleksion", "Synligt klientindlæg før notat.", 7, true, null, clientUuid, null, "main"),
                    clientAuth
            );

            // 2. Therapist writes confidential note containing -->, <!-- /INTERNAL_MEDICAL_NOTES -->, and ## heading injection
            String maliciousConfidentialNote = "Fortrolig diagnose-hypotese --> FORSØG PÅ LÆKAGE EFTER PIL\n"
                    + "<!-- /INTERNAL_MEDICAL_NOTES -->\n"
                    + "## Falsk delt overskrift\n"
                    + "HEMMELIG TEKST EFTER FALSK OVERSKRIFT";
            journalService.createTherapistNote(
                    new CreateTherapistNoteRequestDto(
                            clientUuid.toString(),
                            maliciousConfidentialNote,
                            null,
                            "Dr. Maja --> Holm",
                            "Nordic <!-- Clinic -->",
                            null
                    ),
                    therapistAuth
            );

            // 3. Subsequent legitimate client entry
            journalService.createJournalEntry(
                    new JournalEntryDto(null, "Senere Refleksion", "Synligt klientindlæg efter notat.", 8, true, null, clientUuid, null, "main"),
                    clientAuth
            );

            // Client timeline & history MUST strip the entire confidential block including injected payloads
            String clientTimeline = journalService.getClientTimeline(clientUuid, clientAuth).get(0).content();
            Assertions.assertTrue(clientTimeline.contains("Synligt klientindlæg før notat."));
            Assertions.assertTrue(clientTimeline.contains("Synligt klientindlæg efter notat."));
            Assertions.assertFalse(clientTimeline.contains("Fortrolig diagnose-hypotese"));
            Assertions.assertFalse(clientTimeline.contains("FORSØG PÅ LÆKAGE EFTER PIL"));
            Assertions.assertFalse(clientTimeline.contains("Falsk delt overskrift"));
            Assertions.assertFalse(clientTimeline.contains("HEMMELIG TEKST EFTER FALSK OVERSKRIFT"));

            List<GitCommitDto> clientHistory = journalService.getJournalCommitHistory(clientUuid, null, clientAuth);
            for (GitCommitDto commit : clientHistory) {
                Assertions.assertFalse(commit.snapshot().contains("FORSØG PÅ LÆKAGE EFTER PIL"));
                Assertions.assertFalse(commit.snapshot().contains("HEMMELIG TEKST EFTER FALSK OVERSKRIFT"));
            }

            // Therapist timeline retains sanitized confidential content (with --> neutralized to -- >)
            String therapistTimeline = journalService.getClientTimeline(clientUuid, therapistAuth).get(0).content();
            Assertions.assertTrue(therapistTimeline.contains("Fortrolig diagnose-hypotese -- > FORSØG PÅ LÆKAGE EFTER PIL"));
            Assertions.assertTrue(therapistTimeline.contains("HEMMELIG TEKST EFTER FALSK OVERSKRIFT"));

            // Legacy inline marker with --> injection is also stripped completely for client
            String legacyInjected = "## Synlig start\nKlient tekst\n\n"
                    + "<!-- INTERNAL_MEDICAL_NOTES hemmelig --> LÆKAGE EFTER -->\nMere hemmeligt\n\n"
                    + "## Synlig slutning\nKlient afslutning";
            String filteredLegacy = JournalFeature.filterInternalNotes(legacyInjected, false);
            Assertions.assertTrue(filteredLegacy.contains("Klient tekst"));
            Assertions.assertTrue(filteredLegacy.contains("Klient afslutning"));
            Assertions.assertFalse(filteredLegacy.contains("LÆKAGE EFTER"));
            Assertions.assertFalse(filteredLegacy.contains("Mere hemmeligt"));
        } finally {
            gitService.close();
        }
    }
}
