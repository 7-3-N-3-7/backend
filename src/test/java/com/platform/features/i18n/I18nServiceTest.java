package com.platform.features.i18n;

import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.i18n.I18nFeature.ClinicDatabaseInitializer;
import com.platform.features.i18n.I18nFeature.CreateTranslationEntryRequestDto;
import com.platform.features.i18n.I18nFeature.DeleteLocaleResponseDto;
import com.platform.features.i18n.I18nFeature.I18nController;
import com.platform.features.i18n.I18nFeature.I18nDictionary;
import com.platform.features.i18n.I18nFeature.I18nDictionaryDto;
import com.platform.features.i18n.I18nFeature.I18nDictionaryRepository;
import com.platform.features.i18n.I18nFeature.I18nService;
import com.platform.features.i18n.I18nFeature.LocaleSummaryDto;
import com.platform.features.i18n.I18nFeature.ReplaceTranslationsRequestDto;
import com.platform.features.i18n.I18nFeature.TranslationEntryDto;
import com.platform.features.i18n.I18nFeature.TranslationUpdateRequest;
import com.platform.features.i18n.I18nFeature.UpdateLocaleStatusRequestDto;
import com.platform.features.i18n.I18nFeature.UpsertLocaleRequestDto;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class I18nServiceTest {

    private I18nDictionaryRepository repository;
    private I18nService i18nService;
    private I18nController i18nController;

    @BeforeEach
    public void setUp() {
        repository = Mockito.mock(I18nDictionaryRepository.class);
        i18nService = new I18nService(repository);
        i18nController = new I18nController(i18nService);
    }

    @Test
    public void testGetDictionaryAndControllerEndpoints() {
        Map<String, Object> translations = new HashMap<>();
        translations.put("hello", "hej");
        I18nDictionary dict = new I18nDictionary("da", translations);

        when(repository.findByLocale("da")).thenReturn(Optional.of(dict));

        Optional<I18nDictionary> result = i18nService.getDictionary("da");
        Assertions.assertTrue(result.isPresent());
        Assertions.assertEquals("hej", result.get().getTranslations().get("hello"));
        verify(repository).findByLocale("da");

        ResponseEntity<Map<String, Object>> okResp = i18nController.getDictionary("da");
        Assertions.assertEquals(200, okResp.getStatusCode().value());
        Assertions.assertEquals("hej", okResp.getBody().get("hello"));

        // Fallback to en
        when(repository.findByLocale("de")).thenReturn(Optional.empty());
        I18nDictionary enDict = new I18nDictionary("en", Map.of("hello", "world"));
        when(repository.findByLocale("en")).thenReturn(Optional.of(enDict));

        ResponseEntity<Map<String, Object>> fallbackResp = i18nController.getDictionary("de");
        Assertions.assertEquals(200, fallbackResp.getStatusCode().value());
        Assertions.assertEquals("en", fallbackResp.getHeaders().getFirst("X-Locale-Fallback"));
        Assertions.assertEquals("world", fallbackResp.getBody().get("hello"));

        // NotFound when both missing
        when(repository.findByLocale("en")).thenReturn(Optional.empty());
        Assertions.assertEquals(404, i18nController.getDictionary("de").getStatusCode().value());

        // updateTranslation via Controller
        when(repository.save(any(I18nDictionary.class))).thenAnswer(i -> i.getArguments()[0]);
        TranslationUpdateRequest req = new TranslationUpdateRequest("new_val");
        Assertions.assertEquals("new_val", req.getValue());
        Assertions.assertNull(req.id());
        ResponseEntity<Void> putResp = i18nController.updateTranslation("da", "my_key", req);
        Assertions.assertEquals(200, putResp.getStatusCode().value());
        Assertions.assertEquals("new_val", dict.getTranslations().get("my_key"));
    }

    @Test
    public void testUpdateTranslationNewAndExisting() {
        when(repository.save(any(I18nDictionary.class))).thenAnswer(i -> i.getArguments()[0]);

        Map<String, Object> translations = new HashMap<>();
        translations.put("key1", "val1");
        I18nDictionary dict = new I18nDictionary("da", translations);
        when(repository.findByLocale("da")).thenReturn(Optional.of(dict));

        I18nDictionary updated = i18nService.updateTranslation("da", "key2", "val2");
        Assertions.assertEquals("val2", updated.getTranslations().get("key2"));
        Assertions.assertEquals("val1", updated.getTranslations().get("key1"));

        when(repository.findByLocale("es")).thenReturn(Optional.empty());
        I18nDictionary newDict = i18nService.updateTranslation("es", "greeting", "hola");
        Assertions.assertEquals("es", newDict.getLocale());
        Assertions.assertEquals("hola", newDict.getTranslations().get("greeting"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testI18nServiceAndControllerFullBranches() throws Exception {
        when(repository.save(any(I18nDictionary.class))).thenAnswer(i -> i.getArguments()[0]);

        // 1. Nested dotted key updates & null translations map & null key
        I18nDictionary nullMapDict = new I18nDictionary("xx", null);
        when(repository.findByLocale("xx")).thenReturn(Optional.of(nullMapDict));
        i18nService.updateTranslation("xx", "portal.nav.home", "Home");
        I18nDictionary nested2 = i18nService.updateTranslation("xx", "portal.nav.about", "About");
        I18nDictionary nullKey = i18nService.updateTranslation("xx", null, "Ignored");
        Assertions.assertNotNull(nullKey.getTranslations());
        Map<String, Object> portalMap = (Map<String, Object>) nested2.getTranslations().get("portal");
        Map<String, Object> navMap = (Map<String, Object>) portalMap.get("nav");
        Assertions.assertEquals("Home", navMap.get("home"));
        Assertions.assertEquals("About", navMap.get("about"));

        // 2. deleteTranslationKey (nested, flat, non-map path, null key, not found)
        i18nService.deleteTranslationKey("xx", "portal.nav.home");
        i18nService.deleteTranslationKey("xx", "flatKey");
        i18nService.deleteTranslationKey("xx", "portal.nonexistent.leaf");
        i18nService.deleteTranslationKey("xx", null);
        Assertions.assertThrows(DomainException.class, () -> i18nService.deleteTranslationKey("missing", "k"));

        // 3. createOrUpdateLocale & cloneFromLocale with copyValues
        Map<String, Object> daTrans = new HashMap<>();
        daTrans.put("flat", "Hej");
        Map<String, Object> daNested = new HashMap<>();
        daNested.put("title", "Velkommen");
        daNested.put("sub", Map.of("item", "Værdi"));
        daTrans.put("section", daNested);
        I18nDictionary daDict = new I18nDictionary("da", "Dansk", "🇩🇰", true, daTrans);
        when(repository.findByLocale("da")).thenReturn(Optional.of(daDict));
        when(repository.findByLocale("sv")).thenReturn(Optional.empty());

        I18nDictionary svDict = i18nService.createOrUpdateLocale(" SV ", "Svenska", "🇸🇪", true, "da", true);
        Assertions.assertEquals("sv", svDict.getLocale());
        Assertions.assertEquals("Svenska", svDict.getDisplayName());
        Assertions.assertTrue(svDict.getPublished());

        when(repository.findByLocale("sv")).thenReturn(Optional.of(svDict));
        I18nDictionary svUpdated = i18nService.createOrUpdateLocale("sv", "  ", "", false, "da", true);
        Assertions.assertFalse(svUpdated.getPublished());

        I18nDictionary blankExisting = new I18nDictionary("zz", "", "", null, new HashMap<>());
        when(repository.findByLocale("zz")).thenReturn(Optional.empty()).thenReturn(Optional.of(blankExisting));
        i18nService.createOrUpdateLocale("zz", null, null, null, null, false);
        i18nService.createOrUpdateLocale("zz", "", "", null, "   ", true);

        // 4. replaceDictionaryTranslations & deleteLocale & getAllDictionaries
        when(repository.findByLocale("fr")).thenReturn(Optional.empty());
        I18nDictionary replaced = i18nService.replaceDictionaryTranslations("FR", Map.of("hello", "bonjour"));
        Assertions.assertEquals("bonjour", replaced.getTranslations().get("hello"));
        I18nDictionary replacedNull = i18nService.replaceDictionaryTranslations("FR", null);
        Assertions.assertTrue(replacedNull.getTranslations().isEmpty());

        when(repository.findByLocale("da")).thenReturn(Optional.of(daDict));
        i18nService.deleteLocale("DA");

        // 5. getLocaleSummaries (with reference locale, fallback to en, and empty reference)
        I18nDictionary partialDict = new I18nDictionary("no", "", "", null, Map.of("flat", "Hei", "section", Map.of("title", "   ")));
        I18nDictionary nullLocaleDict = new I18nDictionary(null, Map.of());
        when(repository.findAll()).thenReturn(new ArrayList<>(List.of(daDict, partialDict, nullLocaleDict)));
        Assertions.assertEquals(3, i18nService.getAllDictionaries().size());

        List<LocaleSummaryDto> summaries = i18nService.getLocaleSummaries("da");
        Assertions.assertEquals(2, summaries.size());
        LocaleSummaryDto s0 = summaries.get(0);
        Assertions.assertEquals("da", s0.locale());
        Assertions.assertNotNull(s0.displayName());
        Assertions.assertNotNull(s0.flag());
        Assertions.assertEquals(Boolean.TRUE, s0.published());
        Assertions.assertEquals(s0.translatedCount(), s0.totalReferenceKeys());
        Assertions.assertEquals(s0.totalKeysInDoc(), s0.totalReferenceKeys());
        Assertions.assertEquals(0, s0.missingCount());
        Assertions.assertEquals(100, s0.completionPct());

        when(repository.findByLocale("unknown")).thenReturn(Optional.empty());
        when(repository.findByLocale("en")).thenReturn(Optional.empty());
        Assertions.assertEquals(2, i18nService.getLocaleSummaries("unknown").size());
        Assertions.assertEquals(2, i18nService.getLocaleSummaries("   ").size());
        Assertions.assertEquals(2, i18nService.getLocaleSummaries(null).size());
        Assertions.assertTrue(I18nService.flattenMap(null, "").isEmpty());

        // 6. Direct I18nController endpoint tests
        Assertions.assertEquals(200, i18nController.getLocales("da").getStatusCode().value());
        Assertions.assertThrows(DomainException.class, () -> i18nController.createOrUpdateLocale(null));
        Assertions.assertThrows(DomainException.class, () -> i18nController.createOrUpdateLocale(new UpsertLocaleRequestDto("   ", null, null, null, null, null)));
        Assertions.assertEquals(200, i18nController.createOrUpdateLocale(new UpsertLocaleRequestDto(
                "de",
                "Deutsch",
                "🇩🇪",
                true,
                "da",
                true
        )).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.createOrUpdateLocale(new UpsertLocaleRequestDto("it", null, null, null, null, null)).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.updateLocaleStatus("da", new UpdateLocaleStatusRequestDto(false, "Dansk", "🇩🇰")).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.updateLocaleStatus("da", null).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.updateLocaleStatus("da", new UpdateLocaleStatusRequestDto(null, null, null)).getStatusCode().value());
        ResponseEntity<DeleteLocaleResponseDto> delLocaleResp = i18nController.deleteLocale("da");
        Assertions.assertEquals(200, delLocaleResp.getStatusCode().value());
        Assertions.assertEquals("da", delLocaleResp.getBody().deletedLocale());
        ResponseEntity<I18nDictionaryDto> rawDocResp = i18nController.getRawDocument("da");
        Assertions.assertEquals(200, rawDocResp.getStatusCode().value());
        Assertions.assertNotNull(rawDocResp.getBody().displayName());
        Assertions.assertNotNull(rawDocResp.getBody().flag());
        Assertions.assertNotNull(rawDocResp.getBody().published());
        Assertions.assertNotNull(rawDocResp.getBody().updatedAt());
        Assertions.assertNotNull(rawDocResp.getBody().translations());
        Assertions.assertEquals(404, i18nController.getRawDocument("unknown").getStatusCode().value());
        Assertions.assertEquals(200, i18nController.replaceRawTranslations("da", new ReplaceTranslationsRequestDto(new HashMap<>(Map.of("a", "b")))).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.replaceRawTranslations("da", null).getStatusCode().value());
        Assertions.assertEquals(200, i18nController.deleteTranslationKey("da", "a").getStatusCode().value());

        // 7. Extra branches in I18nService, I18nDictionary, I18nDictionaryDto & ClinicDatabaseInitializer
        I18nDictionary emptyFlatDict = new I18nDictionary("fi", "Suomi", "🇫🇮", true, new HashMap<>());
        emptyFlatDict.setUpdatedAt(null);
        UUID fiUuid = UUID.randomUUID();
        emptyFlatDict.setId(fiUuid);
        emptyFlatDict.setLocale("fi");
        emptyFlatDict.setDisplayName("Suomi");
        emptyFlatDict.setFlag("🇫🇮");
        emptyFlatDict.setTranslations(new HashMap<>());
        I18nDictionaryDto dictDto = I18nDictionaryDto.fromEntity(emptyFlatDict);
        Assertions.assertEquals(fiUuid, dictDto.id());
        Assertions.assertEquals("fi", dictDto.locale());
        ReflectionTestUtils.setField(emptyFlatDict, "published", null);
        Assertions.assertTrue(emptyFlatDict.getPublished());
        emptyFlatDict.setPublished(false);
        Assertions.assertFalse(emptyFlatDict.getPublished());

        I18nDictionary nullNameDict = new I18nDictionary("pt", null, null, true, Map.of("k", "v"));
        when(repository.findAll()).thenReturn(new ArrayList<>(List.of(emptyFlatDict, nullNameDict)));
        i18nService.getLocaleSummaries("unknown");

        Map<String, Object> mapWithNullVal = new HashMap<>();
        mapWithNullVal.put("nullKey", null);
        mapWithNullVal.put("validKey", "val");
        Assertions.assertEquals(1, I18nService.flattenMap(mapWithNullVal, null).size());

        I18nDictionary dictNullTrans = new I18nDictionary("is", null);
        when(repository.findByLocale("is")).thenReturn(Optional.of(dictNullTrans));
        i18nService.deleteTranslationKey("is", "some.key");

        I18nDictionary dictWithMeta = new I18nDictionary("nl", "Nederlands", "🇳🇱", true, new HashMap<>());
        when(repository.findByLocale("nl")).thenReturn(Optional.of(dictWithMeta));
        i18nService.createOrUpdateLocale("nl", null, null, null, "da", false);
        Assertions.assertEquals(200, i18nController.createOrUpdateLocale(new UpsertLocaleRequestDto("nl", null, null, null, null, false)).getStatusCode().value());
        Assertions.assertThrows(DomainException.class, () -> i18nController.createOrUpdateLocale(null));
        Assertions.assertThrows(DomainException.class, () -> i18nController.createOrUpdateLocale(new UpsertLocaleRequestDto(null, null, null, null, null, null)));
        Assertions.assertEquals(200, i18nController.replaceRawTranslations("nl", new ReplaceTranslationsRequestDto(null)).getStatusCode().value());

        I18nDictionary existingNonBlankDict = new I18nDictionary("fr", "Français", "🇫🇷", true, new LinkedHashMap<>(Map.of("k1", "   ")));
        I18nDictionary sourceCloneDict = new I18nDictionary("en", "English", "🇬🇧", true, new LinkedHashMap<>(Map.of("k1", "Val1")));
        when(repository.findByLocale("fr")).thenReturn(Optional.of(existingNonBlankDict));
        when(repository.findByLocale("en")).thenReturn(Optional.of(sourceCloneDict));
        i18nService.createOrUpdateLocale("fr", null, null, null, "en", true);

        I18nDictionary existingNullNameFlagDict = new I18nDictionary("it", null, null, true, new LinkedHashMap<>());
        when(repository.findByLocale("it")).thenReturn(Optional.of(existingNullNameFlagDict));
        i18nService.createOrUpdateLocale("it", null, null, null, null, false);

        // 8. ClinicDatabaseInitializer full coverage
        I18nDictionaryRepository initRepo = Mockito.mock(I18nDictionaryRepository.class);
        I18nDictionary dictWithNullMap = new I18nDictionary("en", null);
        when(initRepo.findByLocale("en")).thenReturn(Optional.of(dictWithNullMap));
        when(initRepo.findByLocale("da")).thenReturn(Optional.empty());
        when(initRepo.findByLocale("fr")).thenReturn(Optional.empty());
        when(initRepo.findByLocale("es")).thenReturn(Optional.empty());
        when(initRepo.findByLocale("de"))
                .thenReturn(Optional.empty())
                .thenThrow(new RuntimeException("Simulated Mongo timeout"));

        ClinicDatabaseInitializer initializer = new ClinicDatabaseInitializer(initRepo);
        initializer.run();
        initializer.run();

        I18nDictionary fullDict = new I18nDictionary("en", "English Custom", "🇬🇧", false, new HashMap<>());
        I18nDictionary blankMetaDict = new I18nDictionary("da", "   ", "   ", null, new HashMap<>());
        when(initRepo.findByLocale(any())).thenReturn(Optional.of(fullDict));
        when(initRepo.findByLocale("da")).thenReturn(Optional.of(blankMetaDict));
        new ClinicDatabaseInitializer(initRepo).run();
    }

    @Test
    public void testAdminEntryCrudEndpoints() {
        when(repository.save(any(I18nDictionary.class))).thenAnswer(i -> i.getArguments()[0]);

        Map<String, Object> daTrans = new LinkedHashMap<>();
        daTrans.put("portal", new LinkedHashMap<>(Map.of("welcome", "Velkommen")));
        daTrans.put("greeting", "Hej");
        I18nDictionary daDict = new I18nDictionary("da", "Dansk", "🇩🇰", true, daTrans);
        daDict.setUpdatedAt(null);
        I18nDictionary nullLocaleDict = new I18nDictionary(null, Map.of("x", "y"));
        when(repository.findAll()).thenReturn(new ArrayList<>(List.of(daDict, nullLocaleDict)));

        List<TranslationEntryDto> entries = i18nController.getAllEntries().getBody();
        Assertions.assertNotNull(entries);
        Assertions.assertEquals(2, entries.size());
        Assertions.assertEquals("da::portal.welcome", entries.get(0).id());
        Assertions.assertEquals("da", entries.get(0).locale());
        Assertions.assertEquals("portal", entries.get(0).namespace());
        Assertions.assertEquals("portal.welcome", entries.get(0).translationKey());
        Assertions.assertEquals("Velkommen", entries.get(0).translationValue());
        Assertions.assertNull(entries.get(0).updatedAt());
        Assertions.assertEquals("Common", entries.get(1).namespace());

        // Create entry validation errors
        Assertions.assertThrows(DomainException.class, () -> i18nController.createEntry(null));
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto(null, "k", "v"))
        );
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto("", "k", "v"))
        );
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto("da", null, "v"))
        );
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto("da", "", "v"))
        );
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto("da", "k", null))
        );
        Assertions.assertThrows(DomainException.class, () ->
                i18nController.createEntry(new CreateTranslationEntryRequestDto("da", "k", ""))
        );

        when(repository.findByLocale("da")).thenReturn(Optional.of(daDict));
        ResponseEntity<TranslationEntryDto> created = i18nController.createEntry(
                new CreateTranslationEntryRequestDto("DA", "Common.save", "Gem")
        );
        Assertions.assertEquals(201, created.getStatusCode().value());
        Assertions.assertEquals("da::Common.save", created.getBody().id());
        Assertions.assertEquals("Common", created.getBody().namespace());
        Assertions.assertNotNull(created.getBody().updatedAt());

        // Delete entry validation errors & success
        Assertions.assertThrows(DomainException.class, () -> i18nService.deleteTranslationEntryById(null));
        Assertions.assertThrows(DomainException.class, () -> i18nController.deleteEntry("invalid"));
        Assertions.assertThrows(DomainException.class, () -> i18nController.deleteEntry("::key"));
        Assertions.assertThrows(DomainException.class, () -> i18nController.deleteEntry("da::"));

        ResponseEntity<Void> deleted = i18nController.deleteEntry("da::portal.welcome");
        Assertions.assertEquals(204, deleted.getStatusCode().value());
    }
<<<<<<< HEAD
<<<<<<< HEAD
=======
=======
>>>>>>> 32f1167ec02847675d27e8d536a2cfaa527d248c

    @Test
    public void testNoArgDictionaryCtorAndNewLocaleBlankMetaBranches() {
        I18nDictionary blankCtor = new I18nDictionary();
        Assertions.assertNotNull(blankCtor.getId());
        Assertions.assertTrue(blankCtor.getPublished());

        when(repository.save(any(I18nDictionary.class))).thenAnswer(i -> i.getArguments()[0]);
        when(repository.findByLocale("nb")).thenReturn(Optional.empty());
        I18nDictionary blankMetaNew = i18nService.createOrUpdateLocale("nb", "   ", "   ", null, null, false);
        Assertions.assertEquals("NB", blankMetaNew.getDisplayName());
        Assertions.assertEquals("🌐", blankMetaNew.getFlag());

        when(repository.findByLocale("fi")).thenReturn(Optional.empty());
        I18nDictionary namedNew = i18nService.createOrUpdateLocale("fi", "Suomi", "🇫🇮", true, null, false);
        Assertions.assertEquals("Suomi", namedNew.getDisplayName());
        Assertions.assertEquals("🇫🇮", namedNew.getFlag());
    }
<<<<<<< HEAD
>>>>>>> c9ea45ecb9ef19e4432870ea358e9a43b62ae47a
=======
>>>>>>> 32f1167ec02847675d27e8d536a2cfaa527d248c
}
