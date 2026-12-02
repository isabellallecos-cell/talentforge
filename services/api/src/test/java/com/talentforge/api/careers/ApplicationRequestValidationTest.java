package com.talentforge.api.careers;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Field limits of the anonymous application form, at and just past each
 * boundary. The Angular form ({@code application-form.ts}) mirrors these.
 */
class ApplicationRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static ApplicationRequest valid() {
        return new ApplicationRequest("Ada Example", "ada@example.org", "+34 600 000 000",
                "I build synthetic things.", true);
    }

    /** Field → message for every violation, sorted by field. */
    private static Map<String, String> violations(ApplicationRequest request) {
        Set<ConstraintViolation<ApplicationRequest>> found = validator.validate(request);
        Map<String, String> byField = new TreeMap<>();
        for (ConstraintViolation<ApplicationRequest> violation : found) {
            byField.merge(violation.getPropertyPath().toString(), violation.getMessage(), (a, b) -> a + "; " + b);
        }
        return byField;
    }

    private static ApplicationRequest withName(String fullName) {
        ApplicationRequest r = valid();
        return new ApplicationRequest(fullName, r.email(), r.phone(), r.coverLetter(), r.privacyConsent());
    }

    private static ApplicationRequest withEmail(String email) {
        ApplicationRequest r = valid();
        return new ApplicationRequest(r.fullName(), email, r.phone(), r.coverLetter(), r.privacyConsent());
    }

    private static ApplicationRequest withPhone(String phone) {
        ApplicationRequest r = valid();
        return new ApplicationRequest(r.fullName(), r.email(), phone, r.coverLetter(), r.privacyConsent());
    }

    private static ApplicationRequest withCoverLetter(String coverLetter) {
        ApplicationRequest r = valid();
        return new ApplicationRequest(r.fullName(), r.email(), r.phone(), coverLetter, r.privacyConsent());
    }

    private static ApplicationRequest withConsent(Boolean consent) {
        ApplicationRequest r = valid();
        return new ApplicationRequest(r.fullName(), r.email(), r.phone(), r.coverLetter(), consent);
    }

    @Test
    void aCompleteApplicationAndTheMinimalOneAreValid() {
        assertThat(violations(valid())).isEmpty();
        assertThat(violations(new ApplicationRequest("Ada", "ada@example.org", null, null, true))).isEmpty();
    }

    @Test
    void namesUpTo120CharactersInAnyScriptAreAccepted() {
        assertThat(violations(withName("x".repeat(120)))).isEmpty();
        assertThat(violations(withName("Zoë Núñez-O'Brien 李小龍 Дарья"))).isEmpty();
        assertThat(violations(withName("x".repeat(121)))).containsOnlyKeys("fullName");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void aNameIsRequired(String fullName) {
        assertThat(violations(withName(fullName))).containsOnlyKeys("fullName");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ada\nExample", "Ada\rExample", "Ada\u0000", "Ada\u001b[31m", "Ada\u007f"})
    void namesWithControlCharactersAreRefused(String fullName) {
        assertThat(violations(withName(fullName)))
                .containsEntry("fullName", "must not contain control characters");
    }

    static Stream<Arguments> emails() {
        String local = "a".repeat(64);
        String at254 = local + "@" + "b".repeat(254 - 64 - 1 - 4) + ".org";
        return Stream.of(
                Arguments.of("ada@example.org", true),
                Arguments.of(" Ada@Example.ORG ", true),
                Arguments.of("ada+jobs@mail.example.co", true),
                Arguments.of(at254, true),
                Arguments.of("a" + at254, false),
                Arguments.of("ada", false),
                Arguments.of("ada@example", false),
                Arguments.of("@example.org", false),
                Arguments.of("ada@@example.org", false),
                Arguments.of("a da@example.org", false),
                Arguments.of("ada@example.org, eve@example.org", false));
    }

    @ParameterizedTest
    @MethodSource("emails")
    void emailAddressesNeedOneAtSignADottedDomainAndAtMost254Characters(String email, boolean accepted) {
        Map<String, String> found = violations(withEmail(email));
        if (accepted) {
            assertThat(found).isEmpty();
        } else {
            assertThat(found).containsOnlyKeys("email");
        }
    }

    @Test
    void aMissingEmailIsRequired() {
        assertThat(violations(withEmail(null))).containsOnlyKeys("email");
        assertThat(violations(withEmail(""))).containsOnlyKeys("email");
    }

    @Test
    void phonesAreOptionalAndLimitedToDialingCharacters() {
        assertThat(violations(withPhone(null))).isEmpty();
        assertThat(violations(withPhone(""))).isEmpty();
        assertThat(violations(withPhone("+34 (600) 000-000.1"))).isEmpty();
        assertThat(violations(withPhone("1".repeat(40)))).isEmpty();
        assertThat(violations(withPhone("1".repeat(41)))).containsOnlyKeys("phone");
        assertThat(violations(withPhone("call me")))
                .containsEntry("phone", "may only contain digits, spaces and + ( ) - .");
        assertThat(violations(withPhone("600\n000"))).containsOnlyKeys("phone");
    }

    @Test
    void coverLettersMaySpanLinesUpTo4000Characters() {
        assertThat(violations(withCoverLetter(null))).isEmpty();
        assertThat(violations(withCoverLetter("Dear team,\n\nI build synthetic things.\r\n"))).isEmpty();
        assertThat(violations(withCoverLetter("y".repeat(4000)))).isEmpty();
        assertThat(violations(withCoverLetter("y".repeat(4001)))).containsOnlyKeys("coverLetter");
    }

    @Test
    void privacyConsentMustBeGiven() {
        assertThat(violations(withConsent(false))).containsEntry("privacyConsent", "must be accepted to apply");
        assertThat(violations(withConsent(null))).containsOnlyKeys("privacyConsent");
    }
}
