package com.talentforge.api.document;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

/**
 * Checks an uploaded resume before anything is stored. The extension picks the
 * expected type and the bytes must match it, so a renamed executable or a
 * macro-enabled Word file is refused whatever Content-Type the browser sent.
 * Nothing is decompressed or rendered: Word files are checked by reading the
 * ZIP central directory only.
 */
public final class ResumeValidator {

    /** 5 MiB; the multipart limit in application.yml is a little higher so this message wins. */
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_FILE_NAME = 255;
    private static final int MAX_ZIP_ENTRIES = 10_000;
    private static final int EOF_WINDOW = 1024;

    private ResumeValidator() {
    }

    /** Throws {@link ResumeRejectedException} unless the size is between 1 byte and {@link #MAX_BYTES}. */
    public static void checkSize(long size) {
        if (size <= 0) {
            throw new ResumeRejectedException("must not be empty");
        }
        if (size > MAX_BYTES) {
            throw new ResumeRejectedException("must be at most 5 MB");
        }
    }

    /** Validates name and content; returns what may be stored. */
    public static ValidatedResume validate(String originalFileName, byte[] content) {
        checkSize(content.length);
        String fileName = cleanFileName(originalFileName);
        ResumeType type = ResumeType.forExtension(extension(fileName));
        if (type == null) {
            throw new ResumeRejectedException("must be a .pdf, .docx or .txt file");
        }
        switch (type) {
            case PDF -> checkPdf(content);
            case DOCX -> checkDocx(content);
            case TEXT -> checkText(content);
        }
        return new ValidatedResume(fileName, type, content, sha256(content));
    }

    /** Last path segment, NFC, without control characters, trimmed. */
    static String cleanFileName(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            throw new ResumeRejectedException("must have a file name");
        }
        if (name.codePointCount(0, name.length()) > MAX_FILE_NAME || name.length() > MAX_FILE_NAME) {
            throw new ResumeRejectedException("file name must be at most 255 characters");
        }
        return name;
    }

    private static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot <= 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void checkPdf(byte[] content) {
        boolean header = content.length >= 8 && startsWith(content, "%PDF-")
                && (content[5] == '1' || content[5] == '2') && content[6] == '.';
        if (!header || indexOf(content, "%%EOF".getBytes(StandardCharsets.US_ASCII),
                Math.max(0, content.length - EOF_WINDOW)) < 0) {
            throw new ResumeRejectedException("is not a valid PDF file");
        }
    }

    private static void checkDocx(byte[] content) {
        Set<String> names = zipEntryNames(content);
        if (names == null || !names.contains("[Content_Types].xml") || !names.contains("word/document.xml")) {
            throw new ResumeRejectedException("is not a valid Word (.docx) document");
        }
        for (String name : names) {
            if (name.toLowerCase(Locale.ROOT).endsWith("vbaproject.bin")) {
                throw new ResumeRejectedException("must not contain macros");
            }
        }
    }

    private static void checkText(byte[] content) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        String text;
        try {
            text = decoder.decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw new ResumeRejectedException("is not UTF-8 plain text");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t' && c != '\f') {
                throw new ResumeRejectedException("is not UTF-8 plain text");
            }
        }
    }

    /**
     * Entry names from the ZIP central directory, or {@code null} if the bytes
     * are not a well-formed single-disk, non-ZIP64 archive.
     */
    static Set<String> zipEntryNames(byte[] zip) {
        if (zip.length < 22 || !(zip[0] == 'P' && zip[1] == 'K' && zip[2] == 3 && zip[3] == 4)) {
            return null;
        }
        int eocd = -1;
        for (int i = zip.length - 22; i >= Math.max(0, zip.length - 22 - 0xFFFF); i--) {
            if (u32(zip, i) == 0x06054b50L) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            return null;
        }
        int entries = u16(zip, eocd + 10);
        long cdSize = u32(zip, eocd + 12);
        long cdOffset = u32(zip, eocd + 16);
        if (u16(zip, eocd + 4) != 0 || entries > MAX_ZIP_ENTRIES || cdOffset + cdSize > eocd) {
            return null;
        }
        Set<String> names = new HashSet<>();
        int pos = (int) cdOffset;
        for (int n = 0; n < entries; n++) {
            if (pos + 46 > eocd || u32(zip, pos) != 0x02014b50L) {
                return null;
            }
            int nameLength = u16(zip, pos + 28);
            int next = pos + 46 + nameLength + u16(zip, pos + 30) + u16(zip, pos + 32);
            if (next > eocd) {
                return null;
            }
            names.add(new String(zip, pos + 46, nameLength, StandardCharsets.UTF_8));
            pos = next;
        }
        return names;
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8;
    }

    private static long u32(byte[] b, int i) {
        return (u16(b, i) | (long) u16(b, i + 2) << 16) & 0xffffffffL;
    }

    private static boolean startsWith(byte[] content, String prefix) {
        byte[] p = prefix.getBytes(StandardCharsets.US_ASCII);
        if (content.length < p.length) {
            return false;
        }
        for (int i = 0; i < p.length; i++) {
            if (content[i] != p[i]) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
