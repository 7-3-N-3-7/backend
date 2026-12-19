package com.platform.core;

import com.platform.core.BaseDomainCore.Identifiable;
import io.cucumber.java.en.And;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Assertions;
import org.springframework.data.mongodb.core.mapping.Document;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class EncapsulationBoundarySteps {

    private static final List<String> PERSISTENCE_ENTITY_FQCNS = List.of(
            "com.platform.features.user.UserFeature$UserEntity",
            "com.platform.features.appointment.AppointmentFeature$Appointment",
            "com.platform.features.journal.JournalFeature$JournalEntry",
            "com.platform.features.journal.JournalFeature$TherapistClinicalNote",
            "com.platform.features.journal.JournalFeature$TherapistNote",
            "com.platform.features.psychotraumatology.PsychotraumatologyFeature$PsychotraumatologyTest",
            "com.platform.features.clinic.ClinicEntities$ClientProfile",
            "com.platform.features.clinic.ClinicEntities$Organisation",
            "com.platform.features.clinic.ClinicEntities$ProviderProfile",
            "com.platform.features.clinic.ClinicEntities$Service",
            "com.platform.features.clinic.ClinicEntities$ClientTherapistHandshake",
            "com.platform.features.i18n.I18nFeature$I18nDictionary",
            "com.platform.features.management.ManagementFeature$ManagementKpi"
    );

    private static final List<String> PORT_INTERFACE_FQCNS = List.of(
            "com.platform.features.clinic.HandshakePort",
            "com.platform.features.clinic.ProviderProfilePort",
            "com.platform.features.clinic.ServiceLookupPort",
            "com.platform.features.journal.JournalFeature$JournalPort",
            "com.platform.features.journal.JournalFeature$JournalAuditPort",
            "com.platform.features.psychotraumatology.PsychotraumatologyFeature$PsychotraumatologyPort",
            "com.platform.features.appointment.AppointmentFeature$AppointmentPort"
    );

    private static final Set<Class<?>> ALLOWED_VALUE_TYPES = Set.of(
            void.class, Void.class,
            boolean.class, Boolean.class,
            int.class, Integer.class,
            long.class, Long.class,
            double.class, Double.class,
            String.class, UUID.class,
            BigDecimal.class, LocalDateTime.class, LocalDate.class, Instant.class
    );

    private final List<String> entityViolations = new ArrayList<>();
    private final List<String> portViolations = new ArrayList<>();

    @Given("the backend platform vertical slices are inspected")
    public void inspectBackendSlices() {
        entityViolations.clear();
        portViolations.clear();
    }

    @When("checking all persistence entities and cross-slice Port interfaces")
    public void evaluateEntitiesAndPorts() throws Exception {
        for (String fqcn : PERSISTENCE_ENTITY_FQCNS) {
            Class<?> clazz = Class.forName(fqcn);
            if (Modifier.isPublic(clazz.getModifiers())) {
                entityViolations.add("Entity is still public: " + fqcn);
            }
        }
        Class<?> gitSvc = Class.forName("com.platform.features.journal.JournalFeature$JournalGitService");
        if (Modifier.isPublic(gitSvc.getModifiers())) {
            entityViolations.add("JournalGitService is still public");
        }

        // Check cross-slice imports in src/main/java/com/platform/features
        Path featuresRoot = Path.of("src/main/java/com/platform/features");
        if (Files.exists(featuresRoot)) {
            Pattern importPattern = Pattern.compile("^import\\s+com\\.platform\\.features\\.([^.]+)\\.([^;]+);", Pattern.MULTILINE);
            try (Stream<Path> walk = Files.walk(featuresRoot)) {
                for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String currentSlice = featuresRoot.relativize(file).getName(0).toString();
                    String source = Files.readString(file);
                    Matcher matcher = importPattern.matcher(source);
                    while (matcher.find()) {
                        String targetSlice = matcher.group(1);
                        String importedSymbol = matcher.group(2);
                        if (!currentSlice.equals(targetSlice)) {
                            if (importedSymbol.contains("Entity")
                                    || importedSymbol.contains("Entities")
                                    || importedSymbol.endsWith(".Appointment")
                                    || importedSymbol.endsWith(".JournalEntry")
                                    || importedSymbol.endsWith(".PsychotraumatologyTest")
                                    || importedSymbol.endsWith(".JournalGitService")) {
                                entityViolations.add(currentSlice + "/" + file.getFileName()
                                        + " imports forbidden cross-slice symbol: com.platform.features."
                                        + targetSlice + "." + importedSymbol);
                            }
                        }
                    }
                }
            }
        }

        for (String fqcn : PORT_INTERFACE_FQCNS) {
            Class<?> portClass;
            try {
                portClass = Class.forName(fqcn);
            } catch (ClassNotFoundException e) {
                portViolations.add("Missing Port interface: " + fqcn);
                continue;
            }
            if (!portClass.isInterface() || !Modifier.isPublic(portClass.getModifiers())) {
                portViolations.add("Port must be a public interface: " + fqcn);
            }
            for (Method method : portClass.getDeclaredMethods()) {
                if (method.isSynthetic()) continue;
                validateContractType(fqcn + "#" + method.getName() + " return", method.getGenericReturnType());
                Type[] params = method.getGenericParameterTypes();
                for (int i = 0; i < params.length; i++) {
                    validateContractType(fqcn + "#" + method.getName() + " param[" + i + "]", params[i]);
                }
            }
        }
    }

    private void validateContractType(String context, Type type) {
        if (type instanceof ParameterizedType pt) {
            Type raw = pt.getRawType();
            if (raw instanceof Class<?> rawClass
                    && (rawClass.equals(Optional.class)
                    || Collection.class.isAssignableFrom(rawClass))) {
                for (Type arg : pt.getActualTypeArguments()) {
                    validateContractType(context + "<arg>", arg);
                }
                return;
            }
            if (raw instanceof Class<?> rawClass && Map.class.isAssignableFrom(rawClass)) {
                portViolations.add(context + " exposes raw Map type instead of immutable record DTO");
                return;
            }
        }
        if (type instanceof Class<?> clazz) {
            if (ALLOWED_VALUE_TYPES.contains(clazz) || clazz.isEnum()) {
                return;
            }
            if (clazz.isRecord()) {
                return;
            }
            if (clazz.isAnnotationPresent(Entity.class)
                    || clazz.isAnnotationPresent(Document.class)
                    || Identifiable.class.isAssignableFrom(clazz)) {
                portViolations.add(context + " leaks persistence entity: " + clazz.getName());
                return;
            }
            portViolations.add(context + " uses non-record mutable type: " + clazz.getName());
        }
    }

    @Then("every persistence entity should be package-private and never imported across vertical slices")
    public void assertEntitiesPackagePrivate() {
        Assertions.assertTrue(
                entityViolations.isEmpty(),
                "Persistence entity encapsulation violations:\n - " + String.join("\n - ", entityViolations)
        );
    }

    @And("every cross-slice Port interface should expose only immutable read-only DTO records or value types")
    public void assertPortsReadOnlyDtos() {
        Assertions.assertTrue(
                portViolations.isEmpty(),
                "Port read-only DTO contract violations:\n - " + String.join("\n - ", portViolations)
        );
    }
}
