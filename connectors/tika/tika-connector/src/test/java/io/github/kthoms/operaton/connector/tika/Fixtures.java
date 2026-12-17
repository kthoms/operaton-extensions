/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

/** Small documents generated for the tests: no binary fixture is committed. */
public final class Fixtures {

    /** The password of {@link #encryptedDocx}: a throwaway value that protects nothing. */
    public static final String PASSWORD = "throwaway-test-value";

    private Fixtures() {}

    /** A Word document with a title, an author, a creation date (ISO, UTC) and one paragraph per text. */
    public static byte[] docx(String title, String author, String created, String... paragraphs) {
        try (XWPFDocument document = new XWPFDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.getProperties().getCoreProperties().setTitle(title);
            document.getProperties().getCoreProperties().setCreator(author);
            document.getProperties().getCoreProperties().setCreated(created);
            for (String paragraph : paragraphs) {
                document.createParagraph().createRun().setText(paragraph);
            }
            document.write(out);
            return out.toByteArray();
        } catch (IOException | InvalidFormatException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An Excel workbook with one sheet; each row is a list of cell texts. */
    public static byte[] xlsx(String sheetName, String[]... rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet sheet = workbook.createSheet(sheetName);
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An Excel 97-2003 workbook (the binary OLE2 format) with one sheet; each row is a list of cell texts. */
    public static byte[] xls(String sheetName, String[]... rows) {
        try (HSSFWorkbook workbook = new HSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet(sheetName);
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A PowerPoint presentation with one slide per text, each in a text box. */
    public static byte[] pptx(String... slideTexts) {
        try (XMLSlideShow show = new XMLSlideShow();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String text : slideTexts) {
                XSLFSlide slide = show.createSlide();
                XSLFTextBox box = slide.createTextBox();
                box.setText(text);
            }
            show.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A Rich Text Format document with one paragraph per text. */
    public static byte[] rtf(String... paragraphs) {
        StringBuilder rtf = new StringBuilder("{\\rtf1\\ansi\\deff0 {\\fonttbl {\\f0 Times New Roman;}}\n");
        for (String paragraph : paragraphs) {
            rtf.append("\\pard ").append(paragraph).append("\\par\n");
        }
        return rtf.append('}').toString().getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * A Word document whose {@code word/document.xml} holds {@code bytes} bytes of pseudo-random letters in one text
     * run: it compresses by about 1.7 to 1, far from the compression ratio that POI and Tika treat as a zip bomb, so
     * only an absolute limit on the unpacked size catches it.
     */
    public static byte[] lowRatioDocx(int bytes) {
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document"
                + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>";
        String tail = "</w:t></w:r></w:p></w:body></w:document>";
        java.util.Random random = new java.util.Random(4711);
        byte[] letters = new byte[bytes];
        for (int i = 0; i < letters.length; i++) {
            letters[i] = (byte) ('a' + random.nextInt(26));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            addWordParts(zip);
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(head.getBytes(StandardCharsets.UTF_8));
            zip.write(letters);
            zip.write(tail.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** The total size of the parts of a zip archive after decompression. */
    public static long unpackedSize(byte[] zip) {
        long total = 0;
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip))) {
            while (in.getNextEntry() != null) {
                total += in.readAllBytes().length;
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return total;
    }

    /** An OpenDocument text document with a title, an author and one paragraph per text. */
    public static byte[] odt(String title, String author, String... paragraphs) {
        StringBuilder body = new StringBuilder();
        for (String paragraph : paragraphs) {
            body.append("<text:p>").append(paragraph).append("</text:p>");
        }
        String mimetype = "application/vnd.oasis.opendocument.text";
        String manifest = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\""
                + " manifest:version=\"1.2\">"
                + "<manifest:file-entry manifest:full-path=\"/\" manifest:media-type=\"" + mimetype + "\"/>"
                + "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"meta.xml\" manifest:media-type=\"text/xml\"/>"
                + "</manifest:manifest>";
        String content = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" office:version=\"1.2\">"
                + "<office:body><office:text>" + body + "</office:text></office:body></office:document-content>";
        String meta = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:meta=\"urn:oasis:names:tc:opendocument:xmlns:meta:1.0\" office:version=\"1.2\">"
                + "<office:meta><dc:title>" + title + "</dc:title>"
                + "<meta:initial-creator>" + author + "</meta:initial-creator></office:meta></office:document-meta>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            byte[] type = mimetype.getBytes(StandardCharsets.US_ASCII);
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(type.length);
            first.setCompressedSize(type.length);
            CRC32 crc = new CRC32();
            crc.update(type);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(type);
            zip.closeEntry();
            put(zip, "META-INF/manifest.xml", manifest);
            put(zip, "content.xml", content);
            put(zip, "meta.xml", meta);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** A password-protected Word document (agile encryption) holding the paragraphs. */
    public static byte[] encryptedDocx(String password, String... paragraphs) {
        return encrypt(docx("Secret", "Alice", "2026-03-04T05:06:07Z", paragraphs), password);
    }

    /** Encrypts an Office Open XML file with a password (agile encryption). */
    public static byte[] encrypt(byte[] plain, String password) {
        try (POIFSFileSystem fs = new POIFSFileSystem();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            EncryptionInfo info = new EncryptionInfo(EncryptionMode.agile);
            Encryptor encryptor = info.getEncryptor();
            encryptor.confirmPassword(password);
            try (OPCPackage opc = OPCPackage.open(new ByteArrayInputStream(plain));
                    OutputStream os = encryptor.getDataStream(fs)) {
                opc.save(os);
            }
            fs.writeFilesystem(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A zip that declares a Word document but whose {@code word/document.xml} is not well-formed XML: it is detected as
     * a Word document and fails in the parser.
     */
    public static byte[] malformedDocx() {
        return wordZip(
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p>");
    }

    /**
     * A Word document whose {@code word/document.xml} expands to about {@code megabytes} MiB of one repeated
     * character, which compresses to a few kilobytes.
     */
    public static byte[] zipBombDocx(int megabytes) {
        String head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document"
                + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>";
        String tail = "</w:t></w:r></w:p></w:body></w:document>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            addWordParts(zip);
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(head.getBytes(StandardCharsets.UTF_8));
            byte[] chunk = "A".repeat(1024 * 1024).getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i < megabytes; i++) {
                zip.write(chunk);
            }
            zip.write(tail.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** A Word-document zip with the given content of {@code word/document.xml}. */
    public static byte[] wordZip(String documentXml) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            addWordParts(zip);
            put(zip, "word/document.xml", documentXml);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static void addWordParts(ZipOutputStream zip) throws IOException {
        put(
                zip,
                "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/word/document.xml\""
                        + " ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                        + "</Types>");
        put(
                zip,
                "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\""
                        + " Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\""
                        + " Target=\"word/document.xml\"/></Relationships>");
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** An HTML page. */
    public static byte[] html(String title, String author, String description, String body) {
        return ("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\"><title>" + title + "</title>"
                        + "<meta name=\"author\" content=\"" + author + "\">"
                        + "<meta name=\"description\" content=\"" + description + "\"></head>"
                        + "<body>" + body + "</body></html>")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** A plain-text e-mail. */
    public static byte[] eml(String subject, String body) {
        return ("From: Alice Example <alice@example.org>\r\n"
                        + "To: bob@example.org, carol@example.org\r\n"
                        + "Subject: " + subject + "\r\n"
                        + "Date: Wed, 04 Mar 2026 05:06:07 +0000\r\n"
                        + "Message-ID: <4711@example.org>\r\n"
                        + "MIME-Version: 1.0\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n"
                        + "\r\n"
                        + body + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** An e-mail with a plain-text body and one attachment (base64, as a mail client sends it). */
    public static byte[] emlWithAttachment(
            String subject, String body, String attachmentName, String attachmentType, byte[] attachment) {
        String boundary = "----=_Part_4711";
        String encoded = java.util.Base64.getMimeEncoder(76, "\r\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(attachment);
        return ("From: Alice Example <alice@example.org>\r\n"
                        + "To: bob@example.org\r\n"
                        + "Subject: " + subject + "\r\n"
                        + "Date: Wed, 04 Mar 2026 05:06:07 +0000\r\n"
                        + "Message-ID: <4712@example.org>\r\n"
                        + "MIME-Version: 1.0\r\n"
                        + "Content-Type: multipart/mixed; boundary=\"" + boundary + "\"\r\n"
                        + "\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n"
                        + "Content-Transfer-Encoding: 7bit\r\n"
                        + "\r\n"
                        + body + "\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Type: " + attachmentType + "; name=\"" + attachmentName + "\"\r\n"
                        + "Content-Transfer-Encoding: base64\r\n"
                        + "Content-Disposition: attachment; filename=\"" + attachmentName + "\"\r\n"
                        + "\r\n"
                        + encoded + "\r\n"
                        + "--" + boundary + "--\r\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    /** The first bytes of a PDF: enough for the detection; the Tika parsers of this connector do not read PDF. */
    public static byte[] pdfHeader() {
        return "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n"
                .getBytes(StandardCharsets.US_ASCII);
    }

    /** The signature and the first chunk of a PNG image. */
    public static byte[] pngHeader() {
        return new byte[] {
            (byte) 0x89,
            'P',
            'N',
            'G',
            0x0D,
            0x0A,
            0x1A,
            0x0A,
            0,
            0,
            0,
            0x0D,
            'I',
            'H',
            'D',
            'R',
            0,
            0,
            0,
            1,
            0,
            0,
            0,
            1,
            8,
            6,
            0,
            0,
            0
        };
    }

    /**
     * A Word document that reads "Visible" and a second part {@code word/hidden.bin} of {@code bytes} bytes, whose
     * local file header is destroyed: only the central directory of the archive still lists the part.
     */
    public static byte[] docxWithHiddenPart(int bytes) {
        java.util.Random random = new java.util.Random(4712);
        byte[] letters = new byte[bytes];
        for (int i = 0; i < letters.length; i++) {
            letters[i] = (byte) ('a' + random.nextInt(26));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            addWordParts(zip);
            put(
                    zip,
                    "word/document.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document"
                            + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r>"
                            + "<w:t>Visible</w:t></w:r></w:p></w:body></w:document>");
            zip.putNextEntry(new ZipEntry("word/hidden.bin"));
            zip.write(letters);
            zip.closeEntry();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] archive = out.toByteArray();
        for (int i = archive.length - 4; i >= 0; i--) {
            if (archive[i] == 'P' && archive[i + 1] == 'K' && archive[i + 2] == 3 && archive[i + 3] == 4) {
                archive[i + 3] = 0;
                return archive;
            }
        }
        throw new IllegalStateException("no local file header");
    }

    /** A Word document with two entries named {@code word/document.xml} (a name that was patched in the bytes). */
    public static byte[] docxWithDuplicateEntry() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            addWordParts(zip);
            put(zip, "word/document.xml", "<w:document xmlns:w=\"x\"/>");
            put(zip, "word/document.xmX", "<w:document xmlns:w=\"x\"/>");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] archive = out.toByteArray();
        byte[] from = "word/document.xmX".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i <= archive.length - from.length; i++) {
            boolean match = true;
            for (int j = 0; j < from.length && match; j++) {
                match = archive[i + j] == from[j];
            }
            if (match) {
                archive[i + from.length - 1] = 'l';
            }
        }
        return archive;
    }
}
