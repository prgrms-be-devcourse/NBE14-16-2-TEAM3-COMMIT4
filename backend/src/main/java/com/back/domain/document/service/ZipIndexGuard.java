package com.back.domain.document.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.ContentTypes;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.internal.ContentTypeManager;
import org.apache.poi.openxml4j.opc.internal.ZipContentTypeManager;
import org.apache.poi.openxml4j.util.ZipFileZipEntrySource;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.zip.utils.ZipFileHelper;

/**
 * docx, pptx 같은 zip 파일을 Tika 에 넘기기 전에, 압축을 풀면 메모리를 다 쓰게 만든 파일인지 본다.
 *
 * <p>Tika 와 POI 는 본문은 조금씩 읽지만, 안에 무엇이 들었는지 적은 목록은 통째로 메모리에 올린다. 그래서 1MB 파일도 목록을 1GB 로
 * 부풀리면 서버 메모리가 바닥난다. 정상 문서의 목록은 수십 KB 정도다. 본문과 그림의 크기는 제한하지 않는다.
 */
final class ZipIndexGuard {

    /** 목록 하나의 압축을 푼 크기. */
    static final int MAX_ENTRY_BYTES = 1024 * 1024;

    /** 목록을 모두 합친 크기. 슬라이드마다 목록이 하나씩 있어서 따로 본다. */
    static final int MAX_TOTAL_BYTES = 10 * 1024 * 1024;

    private static final String CONTENT_TYPES = "[content_types].xml";
    private static final Set<String> INDEX_NAMES = Set.of(CONTENT_TYPES, "mimetype", "meta-inf/manifest.xml");

    private ZipIndexGuard() {}

    /** zip 이 아니면 true. 크기는 파일에 적힌 값을 믿지 않고 실제로 풀면서 센다. */
    static boolean isSafe(TikaInputStream input) throws IOException {
        byte[] head = new byte[4];
        if (!ZipArchiveInputStream.matches(head, input.peek(head))) {
            return true;
        }
        try (ZipFile zip = ZipFileHelper.open(input, null)) {
            // 문서 속성은 파일 이름이 정해져 있지 않아서 POI 와 똑같이 [Content_Types].xml 을 보고 찾는다
            ZipArchiveEntry typesEntry = new ZipFileZipEntrySource(zip).getEntry(CONTENT_TYPES);
            ContentTypeManager types = null;
            if (typesEntry != null) {
                byte[] content = readUpToLimit(zip, typesEntry);
                if (content.length > MAX_ENTRY_BYTES) {
                    return false;
                }
                types = parseTypes(content);
            }

            long total = 0;
            for (ZipArchiveEntry entry : Collections.list(zip.getEntries())) {
                if (isIndex(entry.getName(), types)) {
                    int size = readUpToLimit(zip, entry).length;
                    total += size;
                    if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IOException e) {
            return false; // 잘린 파일처럼 목록을 읽을 수 없으면 docx, pptx 인지도 확인할 수 없다
        }
    }

    private static ContentTypeManager parseTypes(byte[] content) {
        try {
            return new ZipContentTypeManager(new ByteArrayInputStream(content), null);
        } catch (InvalidFormatException | RuntimeException e) {
            return null; // POI 도 여기서 포기하므로 문서 속성까지 읽지 않는다
        }
    }

    private static boolean isIndex(String name, ContentTypeManager types) {
        String lowerName = name.toLowerCase(Locale.ROOT);
        return INDEX_NAMES.contains(lowerName) || lowerName.endsWith(".rels") || isCoreProperties(name, types);
    }

    private static boolean isCoreProperties(String name, ContentTypeManager types) {
        if (types == null) {
            return false;
        }
        try {
            String partName = name.startsWith("/") ? name : "/" + name;
            return ContentTypes.CORE_PROPERTIES_PART.equals(
                    types.getContentType(PackagingURIHelper.createPartName(partName)));
        } catch (InvalidFormatException | RuntimeException e) {
            return false; // 폴더처럼 문서의 부분이 될 수 없는 이름. POI 도 읽지 않는다
        }
    }

    private static byte[] readUpToLimit(ZipFile zip, ZipArchiveEntry entry) throws IOException {
        try (InputStream content = zip.getInputStream(entry)) {
            return content.readNBytes(MAX_ENTRY_BYTES + 1);
        }
    }
}
