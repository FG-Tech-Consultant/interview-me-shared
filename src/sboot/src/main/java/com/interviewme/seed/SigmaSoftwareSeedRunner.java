package com.interviewme.seed;

import com.interviewme.model.Company;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Idempotent seed runner that ensures a Sigma Software Group demo company,
 * a COMPANY_ADMIN user, and one open job posting exist on every boot.
 *
 * <p>Lets the owner click through the full marketplace flow on a fresh
 * environment without manually onboarding a company. Skipped if any piece
 * of the seed already exists (no overwrites). Disable with
 * {@code interviewme.seed.sigma.enabled=false}; set the demo account's initial
 * password with {@code interviewme.seed.sigma.password} / the
 * {@code INTERVIEWME_SEED_SIGMA_PASSWORD} environment variable.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SigmaSoftwareSeedRunner implements ApplicationRunner {

    private static final String SEED_EMAIL = "demo@sigma.software";
    private static final String DEFAULT_SEED_PASSWORD = "SigmaDemo2026!";
    private static final String SEED_TENANT_NAME = "Sigma Software Group";
    private static final String SEED_JOB_SLUG = "senior-fullstack-typescript-sigma";
    private static final String SEED_COMPANY_SLUG = "sigma-software-group";

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final CompanyRepository companyRepository;
    private final JobPostingRepository jobPostingRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${interviewme.seed.sigma.enabled:true}")
    private boolean enabled;

    /**
     * Password for the seeded demo account, used only when the account is created
     * on an empty database. Override with {@code INTERVIEWME_SEED_SIGMA_PASSWORD}
     * in any environment that is reachable from outside localhost; the default is
     * a well-known value published in the README and is meant for local dev only.
     *
     * <p>Rotating the password of an already-seeded account is a database concern,
     * not a seed concern — this runner never overwrites an existing user.
     */
    @Value("${interviewme.seed.sigma.password:" + DEFAULT_SEED_PASSWORD + "}")
    private String seedPassword;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("Sigma seed disabled (interviewme.seed.sigma.enabled=false)");
            return;
        }

        if (userRepository.findByEmail(SEED_EMAIL).isPresent()) {
            // Seed user already exists from a prior boot. Refresh the demo's
            // public-facing fields (description, logo, job description) from the
            // seed every boot so iterations on the demo content land in DEV/PROD
            // without manual SQL. CRUD-editable fields (size, sector, slug, etc.)
            // are only filled if they're still null, to respect any owner edits.
            companyRepository.findAll().stream()
                .filter(c -> SEED_TENANT_NAME.equals(c.getName()))
                .forEach(c -> {
                    if (c.getSlug() == null) c.setSlug(SEED_COMPANY_SLUG);
                    c.setLogoUrl("https://logo.clearbit.com/sigma.software");
                    c.setDescription(sigmaCompanyDescription());
                    companyRepository.save(c);
                    log.info("Sigma seed: refreshed company slug={} desc/logo", c.getSlug());

                    jobPostingRepository.findBySlugAndDeletedAtIsNull(SEED_JOB_SLUG)
                        .ifPresent(j -> {
                            j.setDescription(sigmaJobDescription());
                            j.setRequirements(sigmaJobRequirements());
                            j.setBenefits(sigmaJobBenefits());
                            jobPostingRepository.save(j);
                            log.info("Sigma seed: refreshed job description for slug={}", SEED_JOB_SLUG);
                        });
                });
            log.info("Sigma seed user already present, skipping create");
            return;
        }

        log.info("Seeding Sigma Software Group demo data");

        if (DEFAULT_SEED_PASSWORD.equals(seedPassword)) {
            log.warn(
                "Sigma seed is creating {} with the default, publicly-documented password. "
                    + "Set INTERVIEWME_SEED_SIGMA_PASSWORD on any non-local environment.",
                SEED_EMAIL
            );
        }

        Tenant tenant = new Tenant();
        tenant.setName(SEED_TENANT_NAME);
        tenant = tenantRepository.save(tenant);

        User user = new User();
        user.setTenantId(tenant.getId());
        user.setEmail(SEED_EMAIL);
        user.setPasswordHash(passwordEncoder.encode(seedPassword));
        user.setRole("COMPANY_ADMIN");
        user = userRepository.save(user);

        Company company = new Company();
        company.setTenantId(tenant.getId());
        company.setName(SEED_TENANT_NAME);
        company.setSlug(SEED_COMPANY_SLUG);
        company.setLogoUrl("https://logo.clearbit.com/sigma.software");
        company.setWebsite("https://sigma.software");
        company.setSector("Software Development");
        company.setSize("1001-5000");
        company.setCountry("Sweden");
        company.setCity("Stockholm");
        company.setCountries(List.of(
            "Argentina", "Australia", "Austria", "Brazil", "Bulgaria", "Canada",
            "Colombia", "Czech Republic", "Germany", "Israel", "Mexico", "Poland",
            "Portugal", "Romania", "Singapore", "Sweden", "UAE", "United Kingdom",
            "Ukraine", "USA", "Uzbekistan"
        ));
        company.setDescription(sigmaCompanyDescription());
        company.setActive(true);
        companyRepository.save(company);

        if (jobPostingRepository.findBySlugAndDeletedAtIsNull(SEED_JOB_SLUG).isEmpty()) {
            JobPosting job = new JobPosting();
            job.setTenantId(tenant.getId());
            job.setCompanyId(company.getId());
            job.setTitle("Senior Full-stack Developer (TypeScript)");
            job.setSlug(SEED_JOB_SLUG);
            job.setDescription(sigmaJobDescription());
            job.setRequirements(sigmaJobRequirements());
            job.setBenefits(sigmaJobBenefits());
            job.setLocation("Greater Rio de Janeiro / LATAM / Europe");
            job.setWorkModel("Remote");
            job.setSalaryRange(null);
            job.setExperienceLevel("Senior");
            job.setStatus(JobPostingStatus.ACTIVE);
            job.setRequiredSkills(List.of(
                "TypeScript", "NestJS", "Node.js", "React", "Next.js",
                "PostgreSQL", "Redis", "AWS", "CI/CD"
            ));
            job.setNiceToHaveSkills(List.of(
                "Turborepo", "pnpm", "Monorepo", "Domain-Driven Design"
            ));
            jobPostingRepository.save(job);
            log.info("Sigma seed job posting created: slug={}", SEED_JOB_SLUG);
        }

        log.info(
            "Sigma seed complete: tenantId={} userId={} companySlugLogin={} jobSlug={}",
            tenant.getId(), user.getId(), SEED_EMAIL, SEED_JOB_SLUG
        );
    }

    private static String sigmaCompanyDescription() {
        return "Sigma Software Group is an award-winning IT consultancy and product engineering "
            + "house founded in 2002, headquartered in Stockholm with deep operational roots "
            + "in Kharkiv, Ukraine. Today it brings together 2,100+ engineers across 20+ "
            + "countries to deliver AI-driven SDLC, data and analytics, cloud and "
            + "infrastructure, cybersecurity and embedded/IoT solutions for clients in "
            + "FinTech, AdTech, Aviation, Defense, Healthcare, Logistics and Manufacturing.";
    }

    private static String sigmaJobDescription() {
        return "## Intro\n"
            + "Are you passionate about building scalable, high-load systems and tackling "
            + "complex engineering challenges? Join Sigma Software's team as a Senior "
            + "TypeScript Full Stack Engineer with a strong backend focus, and work on a "
            + "modern, high-impact product alongside a distributed, collaborative team.\n\n"
            + "This role is open to candidates based in LATAM and Europe, offering the "
            + "flexibility to work in a global environment and contribute to cutting-edge "
            + "architecture while enhancing your expertise in backend development.\n\n"
            + "At Sigma Software, we value innovation, technical excellence, and career "
            + "growth. You'll be part of a project where your work directly influences "
            + "product performance, scalability, and user experience.\n\n"
            + "## Customer\n"
            + "Our customer is a leading SaaS provider in the FinTech industry, "
            + "specializing in AI-native revenue platforms for finance and accounting "
            + "teams. Their solutions cover subscription management, billing, and revenue "
            + "operations for companies of all sizes. With a strong focus on compliance, "
            + "scalability, and integration with multiple payment gateways, they help "
            + "businesses streamline financial processes and accelerate growth.\n\n"
            + "## Project\n"
            + "This high-impact project focuses on designing and maintaining backend "
            + "services for distributed systems, with occasional contributions to frontend "
            + "components. You'll work with modern technologies, applying best practices "
            + "in architecture, testing, and code quality. The team operates in a "
            + "collaborative, agile environment, ensuring scalability, reliability, and "
            + "security across all services.\n\n"
            + "Key Technologies: TypeScript, NestJS, Turborepo, React, Next.js, pnpm, "
            + "relational databases, caching systems, AWS, CI/CD.\n\n"
            + "## Responsibilities\n"
            + "- Design, develop, and optimize backend services and APIs for high-load, "
            + "distributed systems\n"
            + "- Contribute to frontend components using React and Next.js when required\n"
            + "- Ensure scalability, reliability, and security across all services\n"
            + "- Apply best practices in software architecture, code quality, and testing\n"
            + "- Participate in code reviews, mentoring, and technical discussions\n"
            + "- Collaborate with product managers, designers, and other engineers to "
            + "deliver end-to-end features";
    }

    private static String sigmaJobRequirements() {
        return "- 5+ years of experience in software engineering\n"
            + "- Strong proficiency in TypeScript with deep backend expertise\n"
            + "- Solid understanding of relational databases and caching systems\n"
            + "- Familiarity with frontend frameworks (React, Next.js)\n"
            + "- Preferred technologies and tools: NestJS, Turborepo, monorepo "
            + "environments (pnpm or similar)\n"
            + "- Knowledge of cloud environments (AWS preferred) and CI/CD practices\n"
            + "- Strong understanding of software architecture principles and "
            + "scalability strategies\n"
            + "- Excellent problem-solving skills and ability to work in a "
            + "collaborative, agile environment\n"
            + "- Upper-Intermediate English level or higher\n\n"
            + "## Will be a plus\n"
            + "- Experience with NestJS and/or Turborepo\n"
            + "- Familiarity with monorepo environments (pnpm or similar)\n"
            + "- AWS expertise\n\n"
            + "## Personal profile\n"
            + "- Enjoys solving complex challenges\n"
            + "- Collaborative mindset in distributed teams\n"
            + "- Strong problem-solving abilities\n"
            + "- Committed to code quality and scalability";
    }

    private static String sigmaJobBenefits() {
        return "- Remote-first across LATAM and Europe\n"
            + "- Career growth and certification budget\n"
            + "- Direct ownership of cutting-edge product architecture\n"
            + "- Collaborative, agile, distributed teams";
    }
}
