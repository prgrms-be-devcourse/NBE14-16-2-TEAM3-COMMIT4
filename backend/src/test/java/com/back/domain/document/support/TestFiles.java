package com.back.domain.document.support;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

/** 테스트용 파일을 코드로 만든다. 저장소가 공개라서 실제 이력서는 쓰지 않는다. */
public final class TestFiles {

    public static final String TEXT = "Sample document";

    private TestFiles() {}

    public static byte[] pdf() throws Exception {
        return pdf(TEXT, null);
    }

    /** 글자가 없는 PDF. 스캔한 PDF 를 대신한다. */
    public static byte[] blankPdf() throws Exception {
        return pdf(null, null);
    }

    public static byte[] encryptedPdf() throws Exception {
        return pdf(TEXT, "secret");
    }

    /** 작지만 글자를 뽑는 데 아주 오래 걸리는 PDF. 첫 쪽에는 글이 있고, 나머지는 그리기 명령만 가득한 내용 하나를 함께 쓴다. */
    public static byte[] slowPdf(int pages) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf())) {
            PDStream content = new PDStream(document);
            try (OutputStream output = content.createOutputStream(COSName.FLATE_DECODE)) {
                output.write("q Q\n".repeat(3_000_000).getBytes(StandardCharsets.US_ASCII));
            }
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                page.setContents(content);
                document.addPage(page);
            }
            return bytes(document::save);
        }
    }

    /** 한 쪽 안에서 그리기 명령이 가득한 그림틀(Form) 하나를 150번 부르는 PDF. 쪽이 넘어가지 않아 중간에 멈추기 어렵다. */
    public static byte[] formPdf() throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            page.setResources(new PDResources());
            document.addPage(page);
            PDFormXObject form = new PDFormXObject(deflated(document, "q Q\n", 3_000_000));
            form.setBBox(page.getMediaBox());
            page.getResources().put(COSName.getPDFName("X"), form);
            page.setContents(deflated(document, "/X Do\n", 150));
            return bytes(document::save);
        }
    }

    /** 4KB 도 안 되지만 한 쪽에 글자 300만 개를 그리는 PDF. 글자마다 위치를 기억하느라 메모리를 아주 많이 쓴다. */
    public static byte[] manyGlyphsPdf() throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf())) {
            PDPage page = document.getPage(0);
            String font = page.getResources().getFontNames().iterator().next().getName();
            PDStream content = new PDStream(document);
            try (OutputStream output = content.createOutputStream(COSName.FLATE_DECODE)) {
                output.write(("BT /" + font + " 12 Tf 10 700 Td (").getBytes(StandardCharsets.US_ASCII));
                output.write("A".repeat(3_000_000).getBytes(StandardCharsets.US_ASCII));
                output.write(") Tj ET".getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            return bytes(document::save);
        }
    }

    /** 글꼴의 글자표(ToUnicode)를 끝없이 다시 쓰는 PDF. 글자를 그리기 전, 글꼴을 읽는 동안 멈춰 있다. */
    public static byte[] fontMapPdf() throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf())) {
            PDResources resources = document.getPage(0).getResources();
            COSDictionary font = resources
                    .getFont(resources.getFontNames().iterator().next())
                    .getCOSObject();
            font.setItem(
                    COSName.TO_UNICODE,
                    deflated(document, "1 beginbfrange <0000> <FFFE> <0041> endbfrange\n", 200_000));
            return bytes(document::save);
        }
    }

    private static PDStream deflated(PDDocument document, String command, int count) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream output = stream.createOutputStream(COSName.FLATE_DECODE)) {
            output.write(command.repeat(count).getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }

    public static byte[] brokenPdf() throws Exception {
        return "%PDF-1.7\nthis is not a real pdf".getBytes(StandardCharsets.UTF_8);
    }

    /** docx, pptx 는 XML 을 담은 zip 이다. 서버에 없는 POI 스키마 라이브러리를 테스트에만 넣지 않으려고 최소 모양을 직접 만든다. */
    public static byte[] docx() throws Exception {
        return docx("<w:p><w:r><w:t>" + TEXT + " 샘플 문서</w:t></w:r></w:p>", "");
    }

    /** 그림 하나와 글이 든 docx. */
    public static byte[] docxWithImage() throws Exception {
        String image =
                "<w:p><w:r><w:drawing><a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
                        + "<a:graphicData><pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:blipFill>"
                        + "<a:blip r:embed=\"rId1\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"/>"
                        + "</pic:blipFill></pic:pic></a:graphicData></a:graphic></w:drawing></w:r></w:p>";
        return docx(
                "<w:p><w:r><w:t>" + TEXT + "</w:t></w:r></w:p>" + image,
                "",
                "word/_rels/document.xml.rels",
                relationships("image", "media/secret-image.png"),
                "word/media/secret-image.png",
                "not a real image");
    }

    /** 글자 수가 length 인 docx. 너무 잘 압축되면 Tika 가 압축 폭탄으로 보므로 무작위 숫자로 채운다. */
    public static byte[] docxOfLength(int length) throws Exception {
        Random random = new Random(1);
        StringBuilder text = new StringBuilder(length);
        while (text.length() < length) {
            text.append((char) ('0' + random.nextInt(10)));
        }
        return docx("<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>", "");
    }

    private static byte[] docx(String body, String moreTypes, String... moreEntries) throws IOException {
        String type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
        String[] entries = {
            "[Content_Types].xml",
            contentTypes("<Default Extension=\"png\" ContentType=\"image/png\"/>"
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"" + type + "\"/>" + moreTypes),
            "_rels/.rels",
            relationships("officeDocument", "word/document.xml"),
            "word/document.xml",
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + body
                    + "</w:body></w:document>"
        };
        String[] all = Arrays.copyOf(entries, entries.length + moreEntries.length);
        System.arraycopy(moreEntries, 0, all, entries.length, moreEntries.length);
        return zip(all);
    }

    public static byte[] encryptedDocx() throws Exception {
        try (POIFSFileSystem fileSystem = new POIFSFileSystem()) {
            Encryptor encryptor = new EncryptionInfo(EncryptionMode.agile).getEncryptor();
            encryptor.confirmPassword("secret");
            try (OPCPackage docx = OPCPackage.open(new ByteArrayInputStream(docx()));
                    OutputStream encrypted = encryptor.getDataStream(fileSystem)) {
                docx.save(encrypted);
            }
            return bytes(fileSystem::writeFilesystem);
        }
    }

    /** .doc 는 POI 로 새로 만들 수 없어서, 지어낸 글로 만든 파일을 넣어 두고 읽는다. */
    public static byte[] doc() throws Exception {
        try (InputStream input = TestFiles.class.getResourceAsStream("/document/sample.doc")) {
            return input.readAllBytes();
        }
    }

    public static byte[] ppt() throws Exception {
        try (HSLFSlideShow slideShow = new HSLFSlideShow()) {
            slideShow.createSlide().addTitle().setText(TEXT);
            return bytes(slideShow::write);
        }
    }

    public static byte[] pptx() throws Exception {
        return pptxWithSlides(1, relationships("slideLayout", "../slideLayouts/none.xml"));
    }

    /** 슬라이드가 count 장이고, 장마다 목록(.rels)이 하나씩 붙은 pptx. */
    public static byte[] pptxWithSlides(int count, String slideRelationships) throws Exception {
        String type = "application/vnd.openxmlformats-officedocument.presentationml.";
        String namespaces = " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"";
        StringBuilder types = new StringBuilder(
                "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"" + type + "presentation.main+xml\"/>");
        StringBuilder ids = new StringBuilder();
        StringBuilder links = new StringBuilder();
        List<String> entries = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            types.append(
                    "<Override PartName=\"/ppt/slides/slide" + i + ".xml\" ContentType=\"" + type + "slide+xml\"/>");
            ids.append("<p:sldId id=\"" + (255 + i) + "\" r:id=\"rId" + i + "\"/>");
            links.append(relationship("rId" + i, "slide", "slides/slide" + i + ".xml"));
            entries.addAll(List.of(
                    "ppt/slides/slide" + i + ".xml",
                    "<p:sld" + namespaces + "><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>" + TEXT
                            + "</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>",
                    "ppt/slides/_rels/slide" + i + ".xml.rels",
                    slideRelationships));
        }
        entries.addAll(List.of(
                "[Content_Types].xml",
                contentTypes(types.toString()),
                "_rels/.rels",
                relationships("officeDocument", "ppt/presentation.xml"),
                "ppt/presentation.xml",
                "<p:presentation" + namespaces + "><p:sldIdLst>" + ids + "</p:sldIdLst></p:presentation>",
                "ppt/_rels/presentation.xml.rels",
                relationships(links.toString())));
        return zip(entries.toArray(String[]::new));
    }

    /** docx 나 pptx 안의 항목 하나에 공백을 넣어 압축을 풀면 megabytes 만큼 커지게 한다. 항목이 없으면 새로 만든다. */
    public static byte[] inflateEntry(byte[] file, String name, int megabytes) throws IOException {
        byte[] spaces = new byte[1024 * 1024];
        Arrays.fill(spaces, (byte) ' ');
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(file));
                ZipOutputStream zip = new ZipOutputStream(output)) {
            byte[] content = "<empty></empty>".getBytes(StandardCharsets.UTF_8);
            for (ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                if (entry.getName().equals(name)) {
                    content = input.readAllBytes();
                } else {
                    zip.putNextEntry(new ZipEntry(entry.getName()));
                    input.transferTo(zip);
                }
            }
            zip.putNextEntry(new ZipEntry(name));
            int firstTagEnd = new String(content, StandardCharsets.ISO_8859_1).indexOf('>') + 1;
            zip.write(content, 0, firstTagEnd);
            for (int i = 0; i < megabytes; i++) {
                zip.write(spaces);
            }
            zip.write(content, firstTagEnd, content.length - firstTagEnd);
        }
        return output.toByteArray();
    }

    /** 문서 속성(제목, 작성자)이 든 docx. 속성 파일의 이름은 만드는 프로그램이 마음대로 정할 수 있다. */
    public static byte[] docxWithProperties(String propertiesName) throws Exception {
        return docx(
                "<w:p><w:r><w:t>" + TEXT + "</w:t></w:r></w:p>",
                "<Override PartName=\"/" + propertiesName
                        + "\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>",
                propertiesName,
                "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\">"
                        + "</cp:coreProperties>");
    }

    /** 이름, 내용, 이름, 내용 순서로 받아 zip 을 만든다. */
    public static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
            }
        }
        return output.toByteArray();
    }

    private static String contentTypes(String overrides) {
        return "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" + overrides + "</Types>";
    }

    private static String relationships(String type, String target) {
        return relationships(relationship("rId1", type, target));
    }

    private static String relationships(String links) {
        return "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + links
                + "</Relationships>";
    }

    private static String relationship(String id, String type, String target) {
        return "<Relationship Id=\"" + id
                + "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/" + type
                + "\" Target=\""
                + target + "\"/>";
    }

    public static byte[] html(String body) {
        return ("<!DOCTYPE html><html><body>" + body + "</body></html>").getBytes(StandardCharsets.UTF_8);
    }

    /** 크기가 정확히 size 바이트인 HTML. 남는 자리는 주석으로 채운다. */
    public static byte[] htmlOfSize(int size) {
        byte[] head = ("<!DOCTYPE html><html><body>" + TEXT + "<!--").getBytes(StandardCharsets.UTF_8);
        byte[] tail = "--></body></html>".getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[size];
        Arrays.fill(result, (byte) 'x');
        System.arraycopy(head, 0, result, 0, head.length);
        System.arraycopy(tail, 0, result, size - tail.length, tail.length);
        return result;
    }

    private static byte[] pdf(String text, String password) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            if (text != null) {
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(100, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            if (password != null) {
                document.protect(new StandardProtectionPolicy(password, password, new AccessPermission()));
            }
            return bytes(document::save);
        }
    }

    private static byte[] bytes(Writer writer) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writer.write(output);
        return output.toByteArray();
    }

    private interface Writer {
        void write(OutputStream output) throws IOException;
    }
}
