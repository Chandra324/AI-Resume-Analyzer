package AI_Driven.Resume.Analyzer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts plain text from an uploaded resume (PDF, DOCX or text). */
@Service
public class ResumeFileParser {

    public String extractText(MultipartFile file) throws Exception {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        byte[] bytes = file.getBytes();

        if (name.endsWith(".pdf")) {
            try (PDDocument doc = Loader.loadPDF(bytes)) {
                return new PDFTextStripper().getText(doc).trim();
            }
        }
        if (name.endsWith(".docx")) {
            try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    if (e.getName().replace('\\', '/').equals("word/document.xml")) {
                        String xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                        return xml.replaceAll("</w:p>", "\n")
                                  .replaceAll("<w:tab/>", " ")
                                  .replaceAll("<[^>]+>", "")
                                  .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                                  .replace("&quot;", "\"").replace("&apos;", "'")
                                  .trim();
                    }
                }
            }
            throw new IllegalArgumentException("Invalid DOCX file");
        }
        if (name.endsWith(".txt") || name.endsWith(".md")) {
            return new String(bytes, StandardCharsets.UTF_8).trim();
        }
        throw new IllegalArgumentException("Unsupported file type. Use PDF, DOCX or TXT.");
    }
}
