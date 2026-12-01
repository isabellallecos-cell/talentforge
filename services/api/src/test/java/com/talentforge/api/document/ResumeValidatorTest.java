package com.talentforge.api.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ResumeValidatorTest {

    @Test
    void acceptsPdfWordAndTextAndDetectsTheType() {
        assertThat(ResumeValidator.validate("cv.pdf", ResumeFixtures.pdf()).type()).isEqualTo(ResumeType.PDF);
        assertThat(ResumeValidator.validate("CV.DOCX", ResumeFixtures.docx()).type()).isEqualTo(ResumeType.DOCX);
        assertThat(ResumeValidator.validate("cv.txt", ResumeFixtures.text()).type()).isEqualTo(ResumeType.TEXT);
    }

    @Test
    void recordsTheSha256OfTheBytes() {
        ValidatedResume resume = ResumeValidator.validate("cv.txt", "abc".getBytes(StandardCharsets.US_ASCII));
        assertThat(resume.sha256()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void keepsOnlyTheLastPathSegmentWithoutControlCharacters() {
        assertThat(ResumeValidator.validate("C:\\Users\\ada\\My CV.pdf", ResumeFixtures.pdf()).fileName())
                .isEqualTo("My CV.pdf");
        assertThat(ResumeValidator.validate("../../etc/cv\u0000\r\n.pdf", ResumeFixtures.pdf()).fileName())
                .isEqualTo("cv.pdf");
        assertThat(ResumeValidator.validate("Zu\u0308rich.txt", ResumeFixtures.text()).fileName())
                .isEqualTo("Z\u00fcrich.txt");
    }

    @Test
    void refusesEmptyAndOversizedFiles() {
        assertRejected("cv.txt", new byte[0], "must not be empty");
        byte[] big = new byte[ResumeValidator.MAX_BYTES + 1];
        Arrays.fill(big, (byte) 'a');
        assertRejected("cv.txt", big, "must be at most 5 MB");
        byte[] limit = Arrays.copyOf(big, ResumeValidator.MAX_BYTES);
        assertThat(ResumeValidator.validate("cv.txt", limit).content()).hasSize(ResumeValidator.MAX_BYTES);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cv.exe", "cv.doc", "cv.html", "cv.svg", "cv", ".pdf", "cv.pdf.exe"})
    void refusesOtherExtensions(String name) {
        assertRejected(name, ResumeFixtures.pdf(), "must be a .pdf, .docx or .txt file");
    }

    @Test
    void refusesMissingAndOverlongNames() {
        assertRejected(null, ResumeFixtures.pdf(), "must have a file name");
        assertRejected("folder/", ResumeFixtures.pdf(), "must have a file name");
        assertRejected("x".repeat(252) + ".pdf", ResumeFixtures.pdf(), "file name must be at most 255 characters");
    }

    @Test
    void refusesContentThatDoesNotMatchTheExtension() {
        byte[] executable = {'M', 'Z', (byte) 0x90, 0, 3, 0, 0, 0, 4, 0};
        assertRejected("cv.pdf", executable, "is not a valid PDF file");
        assertRejected("cv.docx", ResumeFixtures.pdf(), "is not a valid Word (.docx) document");
        assertRejected("cv.txt", executable, "is not UTF-8 plain text");
        assertRejected("cv.pdf", ResumeFixtures.docx(), "is not a valid PDF file");
    }

    @Test
    void refusesTruncatedPdfs() {
        byte[] pdf = ResumeFixtures.pdf();
        assertRejected("cv.pdf", Arrays.copyOf(pdf, pdf.length - 8), "is not a valid PDF file");
        assertRejected("cv.pdf", "%PDF-x.7 %%EOF".getBytes(StandardCharsets.US_ASCII), "is not a valid PDF file");
    }

    @Test
    void refusesZipFilesThatAreNotWordDocuments() {
        assertRejected("cv.docx", ResumeFixtures.zip("readme.txt"), "is not a valid Word (.docx) document");
        assertRejected("cv.docx", ResumeFixtures.zip("[Content_Types].xml", "xl/workbook.xml"),
                "is not a valid Word (.docx) document");
        byte[] docx = ResumeFixtures.docx();
        assertRejected("cv.docx", Arrays.copyOf(docx, docx.length - 10), "is not a valid Word (.docx) document");
    }

    @Test
    void refusesMacroEnabledWordFiles() {
        byte[] docm = ResumeFixtures.zip("[Content_Types].xml", "word/document.xml", "word/vbaProject.bin");
        assertRejected("cv.docx", docm, "must not contain macros");
    }

    @Test
    void refusesTextThatIsNotUtf8OrHasControlCharacters() {
        assertRejected("cv.txt", new byte[] {'a', (byte) 0xC3, '(', 'b'}, "is not UTF-8 plain text");
        assertRejected("cv.txt", "name\u0000".getBytes(StandardCharsets.UTF_8), "is not UTF-8 plain text");
        assertRejected("cv.txt", "esc\u001b[31m".getBytes(StandardCharsets.UTF_8), "is not UTF-8 plain text");
        assertThat(ResumeValidator.validate("cv.txt", "a\tb\r\nc".getBytes(StandardCharsets.UTF_8))).isNotNull();
    }

    private static void assertRejected(String name, byte[] content, String message) {
        assertThatThrownBy(() -> ResumeValidator.validate(name, content))
                .isInstanceOf(ResumeRejectedException.class)
                .hasMessage(message);
    }
}
