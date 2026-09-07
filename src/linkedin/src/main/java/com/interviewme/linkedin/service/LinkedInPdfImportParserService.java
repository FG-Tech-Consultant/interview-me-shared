package com.interviewme.linkedin.service;

import com.interviewme.linkedin.dto.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses a LinkedIn "Save to PDF" profile export (Profile > More > Save to PDF) into the same
 * {@link LinkedInImportData} structure produced by the full-data-export ZIP parser, so both flows
 * feed the identical downstream import/persist path ({@code LinkedInImportMappingService}).
 *
 * <p>Unlike the full ZIP export (clean CSV), the "Save to PDF" export is a rendered two-column
 * document. PDFBox extracts the left sidebar first (Contact, Top Skills, Languages, Certifications)
 * then the main column (name, headline, location, Summary, Experience, Education). Section headers
 * are localized (the sample is pt-BR: "Resumo", "Experiência", "Formação acadêmica"). This parser is
 * heuristic and best-effort: core fields (name, headline, location, summary, skills, languages) are
 * extracted reliably; experiences/education are anchored on date-range lines.
 */
@Service
@Slf4j
public class LinkedInPdfImportParserService {

    // Localized section headers (lowercased, exact-match per line)
    private static final Set<String> SUMMARY_HEADERS = Set.of("summary", "resumo", "about", "sobre", "acerca de");
    private static final Set<String> EXPERIENCE_HEADERS = Set.of("experience", "experiência", "experiencia");
    private static final Set<String> EDUCATION_HEADERS = Set.of("education", "formação acadêmica", "formacao academica", "educación", "educacion", "formación");
    private static final Set<String> SKILLS_HEADERS = Set.of("top skills", "principais competências", "principais competencias", "skills", "competências", "competencias", "aptitudes principales");
    private static final Set<String> LANGUAGES_HEADERS = Set.of("languages", "idiomas", "lenguajes");
    private static final Set<String> CONTACT_HEADERS = Set.of("contact", "contato", "contacto");
    private static final Set<String> CERTIFICATIONS_HEADERS = Set.of("certifications", "certificações", "certificacoes", "licenses & certifications", "certificaciones");
    private static final Set<String> PUBLICATIONS_HEADERS = Set.of("publications", "publicações", "publicacoes", "publicaciones");
    private static final Set<String> HONORS_HEADERS = Set.of("honors-awards", "honors & awards", "honras e prêmios", "honras e premios");

    private static final Pattern PAGE_MARKER = Pattern.compile("(?i)^\\s*page\\s+\\d+\\s+of\\s+\\d+\\s*$");
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d{2}");
    private static final Pattern DATE_RANGE = Pattern.compile(
            "(?i).*(19|20)\\d{2}.*[\\-–].*(present|atual|o momento|actualidad|(19|20)\\d{2}).*");
    private static final Pattern DURATION_ONLY = Pattern.compile(
            "(?i)^\\(?\\d+\\s+(ano|anos|year|years|mês|meses|mes|month|months|yr|yrs|mo|mos)(\\s+\\d+\\s+(mês|meses|mes|month|months|mo|mos))?\\)?$");
    private static final Pattern PRESENT = Pattern.compile("(?i)present|atual|o momento|actualidad");

    public LinkedInImportData parsePdf(InputStream pdfInputStream) {
        List<String> warnings = new ArrayList<>();
        try {
            String fullText = extractText(pdfInputStream);
            if (fullText == null || fullText.isBlank()) {
                warnings.add("PDF is empty or contains no extractable text");
                return empty(warnings);
            }

            List<String> lines = normalizeLines(fullText);
            Map<String, Integer> headers = locateHeaders(lines);

            LinkedInProfileData profile = extractProfile(lines, headers, warnings);
            List<LinkedInPositionData> positions = extractPositions(lines, headers, warnings);
            List<LinkedInEducationData> education = extractEducation(lines, headers, warnings);
            List<String> skills = extractSkills(lines, headers, warnings);
            List<String> languages = extractLanguages(lines, headers, warnings);

            log.info("LinkedIn PDF parsed: profile={}, positions={}, education={}, skills={}, languages={}",
                    profile != null, positions.size(), education.size(), skills.size(), languages.size());

            return new LinkedInImportData(profile, positions, education, skills, languages, List.of(), List.of(), warnings);
        } catch (IOException e) {
            log.error("Failed to parse LinkedIn PDF", e);
            warnings.add("Failed to read PDF file: " + e.getMessage());
            return empty(warnings);
        }
    }

    private LinkedInImportData empty(List<String> warnings) {
        return new LinkedInImportData(null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), warnings);
    }

    private String extractText(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        try (PDDocument document = Loader.loadPDF(bytes)) {
            // NOTE: default (unsorted) extraction keeps LinkedIn's two-column "Save to PDF" layout in
            // the order we rely on: sidebar block (Contact, Top Skills, Languages, Certifications)
            // first, then the main column (name, headline, location, Summary, Experience, Education).
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(document);
        }
    }

    private List<String> normalizeLines(String fullText) {
        List<String> lines = new ArrayList<>();
        for (String raw : fullText.split("\\r?\\n")) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (PAGE_MARKER.matcher(line).matches()) continue;
            lines.add(line);
        }
        return lines;
    }

    private Map<String, Integer> locateHeaders(List<String> lines) {
        Map<String, Integer> headers = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String key = matchHeaderKey(lines.get(i));
            if (key != null) {
                headers.putIfAbsent(key, i); // first occurrence wins
            }
        }
        return headers;
    }

    private String matchHeaderKey(String line) {
        String l = line.toLowerCase(Locale.ROOT).strip();
        if (SUMMARY_HEADERS.contains(l)) return "summary";
        if (EXPERIENCE_HEADERS.contains(l)) return "experience";
        if (EDUCATION_HEADERS.contains(l)) return "education";
        if (SKILLS_HEADERS.contains(l)) return "skills";
        if (LANGUAGES_HEADERS.contains(l)) return "languages";
        if (CONTACT_HEADERS.contains(l)) return "contact";
        if (CERTIFICATIONS_HEADERS.contains(l)) return "certifications";
        if (PUBLICATIONS_HEADERS.contains(l)) return "publications";
        if (HONORS_HEADERS.contains(l)) return "honors";
        return null;
    }

    private boolean isHeader(String line) {
        return matchHeaderKey(line) != null;
    }

    /** Index of the next header strictly after {@code from}, or {@code end} if none. */
    private int nextHeaderAfter(List<String> lines, int from, int end) {
        for (int i = from; i < end && i < lines.size(); i++) {
            if (isHeader(lines.get(i))) return i;
        }
        return Math.min(end, lines.size());
    }

    // ==================== PROFILE (name, headline, location, summary) ====================

    private LinkedInProfileData extractProfile(List<String> lines, Map<String, Integer> headers, List<String> warnings) {
        Integer summaryIdx = headers.get("summary");
        String fullName = null;
        String headline = null;
        String location = null;
        String summary = null;

        if (summaryIdx != null && summaryIdx >= 1) {
            location = lines.get(summaryIdx - 1);

            // Name/headline block sits in the lines just above the location line.
            int windowStart = Math.max(0, summaryIdx - 8);
            int nameIdx = findNameLine(lines, windowStart, summaryIdx - 1);
            if (nameIdx < 0) {
                nameIdx = Math.max(windowStart, summaryIdx - 4);
            }

            StringBuilder region = new StringBuilder();
            for (int i = nameIdx; i <= summaryIdx - 2; i++) {
                if (!region.isEmpty()) region.append(' ');
                region.append(lines.get(i));
            }
            String block = region.toString().replaceAll("\\s+", " ").strip();

            int dash = block.indexOf(" - ");
            if (dash > 0 && looksLikeName(block.substring(0, dash))) {
                fullName = block.substring(0, dash).strip();
                headline = block.substring(dash + 3).strip();
            } else {
                fullName = lines.get(nameIdx);
                headline = block.length() > fullName.length()
                        ? block.substring(fullName.length()).strip() : null;
            }

            // Summary body: from after the marker to the next header (typically Experience).
            int sumEnd = nextHeaderAfter(lines, summaryIdx + 1, lines.size());
            StringBuilder sb = new StringBuilder();
            for (int i = summaryIdx + 1; i < sumEnd; i++) {
                if (!sb.isEmpty()) sb.append('\n');
                sb.append(lines.get(i));
            }
            summary = sb.isEmpty() ? null : sb.toString().strip();
        } else {
            warnings.add("Could not locate the Summary/About section in the PDF; profile fields may be incomplete");
            if (!lines.isEmpty()) fullName = lines.get(0);
        }

        if (fullName == null || fullName.isBlank()) {
            warnings.add("Could not extract name from PDF");
            return new LinkedInProfileData(null, null, blankToNull(headline), blankToNull(summary), blankToNull(location), null);
        }

        String[] nameParts = splitName(fullName);
        return new LinkedInProfileData(
                nameParts[0], nameParts[1],
                blankToNull(headline), blankToNull(summary), blankToNull(location), null);
    }

    private int findNameLine(List<String> lines, int start, int end) {
        for (int i = start; i <= end && i < lines.size(); i++) {
            String line = lines.get(i);
            int dash = line.indexOf(" - ");
            if (dash > 0 && looksLikeName(line.substring(0, dash))) {
                return i;
            }
        }
        return -1;
    }

    private boolean looksLikeName(String candidate) {
        String c = candidate.strip();
        if (c.isEmpty() || c.length() > 60) return false;
        String[] words = c.split("\\s+");
        if (words.length < 1 || words.length > 5) return false;
        for (String w : words) {
            if (w.isEmpty()) return false;
            if (w.chars().anyMatch(Character::isDigit)) return false;
            if (!Character.isLetter(w.charAt(0)) || !Character.isUpperCase(w.charAt(0))) return false;
        }
        return true;
    }

    private String[] splitName(String fullName) {
        String[] tokens = fullName.strip().split("\\s+");
        if (tokens.length == 1) return new String[]{tokens[0], null};
        String first = tokens[0];
        String last = String.join(" ", Arrays.copyOfRange(tokens, 1, tokens.length));
        return new String[]{first, last};
    }

    // ==================== EXPERIENCE ====================

    private List<LinkedInPositionData> extractPositions(List<String> lines, Map<String, Integer> headers, List<String> warnings) {
        Integer expIdx = headers.get("experience");
        if (expIdx == null) {
            warnings.add("Experience section not found in PDF");
            return List.of();
        }
        int start = expIdx + 1;
        int end = nextHeaderAfter(lines, start, lines.size());

        // Anchor positions on date-range lines.
        List<Integer> anchors = new ArrayList<>();
        for (int i = start; i < end; i++) {
            String line = lines.get(i);
            if (DATE_RANGE.matcher(line).matches() && line.length() <= 90 && !DURATION_ONLY.matcher(line).matches()) {
                anchors.add(i);
            }
        }
        if (anchors.isEmpty()) {
            warnings.add("No dated positions could be parsed from the Experience section");
            return List.of();
        }

        List<LinkedInPositionData> positions = new ArrayList<>();
        String lastGroupCompany = null;

        for (int a = 0; a < anchors.size(); a++) {
            int dateIdx = anchors.get(a);
            String title = (dateIdx - 1 >= start) ? lines.get(dateIdx - 1) : null;

            // Company resolution.
            String company;
            if (dateIdx - 2 >= start) {
                String c2 = lines.get(dateIdx - 2);
                if (DURATION_ONLY.matcher(c2).matches()) {
                    // grouped company: "Company\n<duration>\n<title>\n<date>"
                    company = (dateIdx - 3 >= start) ? lines.get(dateIdx - 3) : lastGroupCompany;
                    if (company != null) lastGroupCompany = company;
                } else if (looksLikeCompany(c2)) {
                    company = c2;
                    lastGroupCompany = c2;
                } else {
                    company = lastGroupCompany; // additional role within the previous company group
                }
            } else {
                company = lastGroupCompany;
            }

            // Dates.
            String startDate = firstYear(lines.get(dateIdx));
            String endDate = PRESENT.matcher(lines.get(dateIdx)).find() ? null : secondYear(lines.get(dateIdx));

            // Optional location line directly under the date.
            int bodyStart = dateIdx + 1;
            String location = null;
            if (bodyStart < end && looksLikeLocation(lines.get(bodyStart))) {
                location = lines.get(bodyStart);
                bodyStart++;
            }

            // Description: up to the next anchor (or section end), trimming trailing
            // header lines of the following block (company / duration).
            int bodyEnd = (a + 1 < anchors.size()) ? anchors.get(a + 1) - 1 : end;
            List<String> body = new ArrayList<>();
            for (int i = bodyStart; i < bodyEnd && i < end; i++) {
                body.add(lines.get(i));
            }
            while (!body.isEmpty()) {
                String last = body.get(body.size() - 1);
                if (DURATION_ONLY.matcher(last).matches() || looksLikeCompany(last)) {
                    body.remove(body.size() - 1);
                } else {
                    break;
                }
            }
            String description = body.isEmpty() ? null : String.join("\n", body).strip();

            positions.add(new LinkedInPositionData(
                    blankToNull(company),
                    blankToNull(title),
                    blankToNull(description),
                    blankToNull(location),
                    startDate,
                    endDate));
        }
        return positions;
    }

    private boolean looksLikeCompany(String line) {
        String l = line.strip();
        if (l.length() < 2 || l.length() > 70) return false;
        if (DURATION_ONLY.matcher(l).matches()) return false;
        if (DATE_RANGE.matcher(l).matches()) return false;
        char c0 = l.charAt(0);
        if (c0 == '•' || c0 == '–' || c0 == '-' || c0 == '*' || c0 == '·') return false;
        if (l.endsWith(".")) return false;
        if (l.contains(" | ")) return false; // typical of headlines/titles
        if (l.toLowerCase(Locale.ROOT).startsWith("technologies")) return false;
        long commas = l.chars().filter(ch -> ch == ',').count();
        if (commas >= 2) return false;
        return l.split("\\s+").length <= 9;
    }

    private boolean looksLikeLocation(String line) {
        String l = line.strip();
        if (l.isEmpty() || l.length() > 60) return false;
        char c0 = l.charAt(0);
        if (c0 == '•' || c0 == '–' || c0 == '·') return false;
        if (l.endsWith(".")) return false;
        if (DATE_RANGE.matcher(l).matches() || DURATION_ONLY.matcher(l).matches()) return false;
        boolean hasGeoSeparator = l.contains(",") || l.contains(" / ") || l.contains(" - ");
        return hasGeoSeparator && l.split("\\s+").length <= 8;
    }

    // ==================== EDUCATION ====================

    private List<LinkedInEducationData> extractEducation(List<String> lines, Map<String, Integer> headers, List<String> warnings) {
        Integer eduIdx = headers.get("education");
        if (eduIdx == null) {
            warnings.add("Education section not found in PDF");
            return List.of();
        }
        int start = eduIdx + 1;
        int end = nextHeaderAfter(lines, start, lines.size());

        List<LinkedInEducationData> education = new ArrayList<>();
        String pendingSchool = null;
        for (int i = start; i < end; i++) {
            String line = lines.get(i);
            if (isDetailLine(line)) {
                String[] parsed = parseDegreeLine(line);
                education.add(new LinkedInEducationData(
                        blankToNull(pendingSchool),
                        blankToNull(parsed[0]),
                        blankToNull(parsed[1]),
                        blankToNull(parsed[2]),
                        blankToNull(parsed[3]),
                        null, null));
                pendingSchool = null;
            } else {
                if (pendingSchool != null) {
                    // two consecutive non-detail lines: previous was a school with no parsed detail
                    education.add(new LinkedInEducationData(blankToNull(pendingSchool), null, null, null, null, null, null));
                }
                pendingSchool = line;
            }
        }
        if (pendingSchool != null) {
            education.add(new LinkedInEducationData(blankToNull(pendingSchool), null, null, null, null, null, null));
        }
        return education;
    }

    private boolean isDetailLine(String line) {
        if (line.contains("·")) return true;
        // "(2006 - 2011)" or "(2011)" style year markers
        return line.matches(".*\\(\\s*(19|20)\\d{2}.*\\).*");
    }

    /** Returns [degree, fieldOfStudy, startYear, endYear]. */
    private String[] parseDegreeLine(String line) {
        String startYear = null;
        String endYear = null;
        Matcher m = YEAR.matcher(line);
        if (m.find()) {
            startYear = m.group();
            if (m.find()) endYear = m.group();
        }

        // Strip the trailing "· (....)" / "(....)" date portion.
        String body = line.replaceAll("·.*$", "").replaceAll("\\(\\s*(19|20)\\d{2}.*$", "").strip();
        body = body.replaceAll("[·\\-–]\\s*$", "").strip();

        String degree = body;
        String field = null;
        int comma = body.indexOf(',');
        if (comma > 0) {
            degree = body.substring(0, comma).strip();
            field = body.substring(comma + 1).strip();
        }
        return new String[]{degree, field, startYear, endYear};
    }

    // ==================== SKILLS / LANGUAGES (sidebar) ====================

    private List<String> extractSkills(List<String> lines, Map<String, Integer> headers, List<String> warnings) {
        Integer idx = headers.get("skills");
        if (idx == null) {
            warnings.add("Top Skills section not found in PDF");
            return List.of();
        }
        int end = nextHeaderAfter(lines, idx + 1, lines.size());
        List<String> skills = new ArrayList<>();
        for (int i = idx + 1; i < end; i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.length() > 60) continue;
            if (line.endsWith(".")) continue;
            skills.add(line);
        }
        return skills;
    }

    private List<String> extractLanguages(List<String> lines, Map<String, Integer> headers, List<String> warnings) {
        Integer idx = headers.get("languages");
        if (idx == null) {
            warnings.add("Languages section not found in PDF");
            return List.of();
        }
        int end = nextHeaderAfter(lines, idx + 1, lines.size());
        List<String> languages = new ArrayList<>();
        for (int i = idx + 1; i < end; i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty()) continue;
            // "Inglês (Full Professional)" -> "Inglês - Fluent"
            String name = line;
            String proficiency = null;
            int paren = line.indexOf('(');
            if (paren > 0 && line.endsWith(")")) {
                name = line.substring(0, paren).strip();
                proficiency = line.substring(paren + 1, line.length() - 1).strip();
            }
            if (name.isEmpty()) continue;
            String mapped = mapProficiency(proficiency);
            languages.add(mapped != null ? name + " - " + mapped : name);
        }
        return languages;
    }

    private String mapProficiency(String proficiency) {
        if (proficiency == null || proficiency.isBlank()) return null;
        String lower = proficiency.toLowerCase(Locale.ROOT).strip();
        if (lower.contains("native") || lower.contains("bilingual") || lower.contains("nativ")) return "Native";
        if (lower.contains("full professional")) return "Fluent";
        if (lower.contains("professional working")) return "Advanced";
        if (lower.contains("limited working")) return "Intermediate";
        if (lower.contains("elementary")) return "Basic";
        return proficiency.strip();
    }

    // ==================== HELPERS ====================

    private String firstYear(String line) {
        Matcher m = YEAR.matcher(line);
        return m.find() ? m.group() : null;
    }

    private String secondYear(String line) {
        Matcher m = YEAR.matcher(line);
        if (m.find() && m.find()) return m.group();
        return null;
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.strip();
    }
}
