package com.interviewme.linkedin.service;

import com.interviewme.linkedin.dto.LinkedInEducationData;
import com.interviewme.linkedin.dto.LinkedInImportData;
import com.interviewme.linkedin.dto.LinkedInPositionData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Parses the committed LinkedIn "Save to PDF" export fixture and asserts the extracted profile data
 * is non-empty and sane. Pure unit test — no Spring context, no DB — exercising the heuristic parser
 * end-to-end against a real (pt-BR locale) export.
 */
class LinkedInPdfImportParserServiceTest {

    private static final String FIXTURE = "linkedin-test-data/FernandoGomes_Linkedin_savetopdf.pdf";

    private LinkedInPdfImportParserService parser;

    @BeforeEach
    void setUp() {
        parser = new LinkedInPdfImportParserService();
    }

    private LinkedInImportData parseFixture() throws Exception {
        try (InputStream in = new ClassPathResource(FIXTURE).getInputStream()) {
            return parser.parsePdf(in);
        }
    }

    @Test
    void parsePdf_extractsProfileIdentity() throws Exception {
        LinkedInImportData data = parseFixture();

        assertThat(data).isNotNull();
        assertThat(data.profile()).isNotNull();
        // Name is split into first/last and is non-blank.
        assertThat(data.profile().firstName()).isNotBlank();
        assertThat(data.profile().lastName()).isNotBlank();
        String fullName = (data.profile().firstName() + " " + data.profile().lastName());
        assertThat(fullName).containsIgnoringCase("Fernando");
        assertThat(fullName).containsIgnoringCase("Gomes");

        // Headline / summary / location are present and meaningful.
        assertThat(data.profile().headline()).isNotBlank();
        assertThat(data.profile().summary()).isNotBlank();
        assertThat(data.profile().summary()).containsIgnoringCase("years");
        assertThat(data.profile().location()).isNotBlank();
        assertThat(data.profile().location()).containsIgnoringCase("Paulo");
    }

    @Test
    void parsePdf_extractsExperiences() throws Exception {
        LinkedInImportData data = parseFixture();

        assertThat(data.positions()).isNotEmpty();
        // First (most recent) position should have a sane company + title.
        LinkedInPositionData first = data.positions().get(0);
        assertThat(first.companyName()).isNotBlank();
        assertThat(first.title()).isNotBlank();
        assertThat(first.startDate()).matches("\\d{4}");

        // Every parsed position has at least a company or a title.
        assertThat(data.positions()).allSatisfy(p ->
                assertThat((p.companyName() != null && !p.companyName().isBlank())
                        || (p.title() != null && !p.title().isBlank())).isTrue());
    }

    @Test
    void parsePdf_extractsEducation() throws Exception {
        LinkedInImportData data = parseFixture();

        assertThat(data.education()).isNotEmpty();
        LinkedInEducationData edu = data.education().get(0);
        assertThat(edu.schoolName()).isNotBlank();
    }

    @Test
    void parsePdf_extractsSkillsAndLanguages() throws Exception {
        LinkedInImportData data = parseFixture();

        assertThat(data.skills()).isNotEmpty();
        assertThat(data.skills()).allSatisfy(s -> assertThat(s).isNotBlank());
        // Top skills sidebar includes "Spring" in the fixture.
        assertThat(data.skills()).anyMatch(s -> s.equalsIgnoreCase("Spring"));

        assertThat(data.languages()).isNotEmpty();
        assertThat(data.languages()).allSatisfy(l -> assertThat(l).isNotBlank());
    }
}
