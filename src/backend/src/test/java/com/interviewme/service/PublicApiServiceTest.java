package com.interviewme.service;

import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.exception.InsufficientBalanceException;
import com.interviewme.billing.model.CoinWallet;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.dto.publicapi.PageResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateDetailResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateResponse;
import com.interviewme.dto.publicapi.PublicApiJobResponse;
import com.interviewme.dto.publicapi.SkillTaxonomyResponse;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.model.User;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.security.OAuth2Principal;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PublicApiService")
class PublicApiServiceTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private JobApplicationRepository jobApplicationRepository;
    @Mock private ProfileRepository profileRepository;
    @Mock private CompanyRepository companyRepository;
    @Mock private UserRepository userRepository;
    @Mock private SkillRepository skillRepository;
    @Mock private PublicCompanyService publicCompanyService;
    @Mock private JobPostingService jobPostingService;
    @Mock private LeadsService leadsService;
    @Mock private ProfileService profileService;
    @Mock private CoinWalletService coinWalletService;
    @Mock private BillingProperties billingProperties;

    @InjectMocks
    private PublicApiService publicApiService;

    private OAuth2Principal principal;

    @BeforeEach
    void setUp() {
        principal = new OAuth2Principal(100L, 200L, "client-mcp", Set.of("candidates:read"));
    }

    private JobPosting buildJob(Long id, Long tenantId, String slug) {
        JobPosting j = new JobPosting();
        j.setId(id);
        j.setTenantId(tenantId);
        j.setTitle("Senior Engineer");
        j.setSlug(slug);
        j.setDescription("desc");
        j.setStatus(JobPostingStatus.ACTIVE);
        j.setCreatedAt(OffsetDateTime.now());
        j.setUpdatedAt(OffsetDateTime.now());
        return j;
    }

    private Profile buildProfile(Long id, Long tenantId) {
        Profile p = new Profile();
        p.setId(id);
        p.setTenantId(tenantId);
        p.setUserId(500L);
        p.setFullName("Jane Doe");
        p.setHeadline("Senior Java Engineer");
        p.setSummary("hi");
        p.setLocation("Berlin");
        return p;
    }

    @Nested
    @DisplayName("getJobBySlug — ADR-007 EP-2")
    class GetJobBySlug {

        @Test
        @DisplayName("returns job when slug matches and tenant owns it")
        void returnsJobForOwnTenant() {
            JobPosting job = buildJob(1L, 100L, "senior-eng");
            when(jobPostingRepository.findBySlugAndDeletedAtIsNull("senior-eng"))
                .thenReturn(Optional.of(job));

            PublicApiJobResponse result = publicApiService.getJobBySlug(100L, "senior-eng");

            assertThat(result.id()).isEqualTo(1L);
            assertThat(result.slug()).isEqualTo("senior-eng");
        }

        @Test
        @DisplayName("throws AccessDenied when slug belongs to other tenant")
        void rejectsCrossTenantSlug() {
            JobPosting job = buildJob(1L, 999L, "senior-eng");
            when(jobPostingRepository.findBySlugAndDeletedAtIsNull("senior-eng"))
                .thenReturn(Optional.of(job));

            assertThatThrownBy(() -> publicApiService.getJobBySlug(100L, "senior-eng"))
                .isInstanceOf(AccessDeniedException.class);
        }

        @Test
        @DisplayName("throws EntityNotFound when slug unknown")
        void notFoundForUnknownSlug() {
            when(jobPostingRepository.findBySlugAndDeletedAtIsNull("missing"))
                .thenReturn(Optional.empty());

            assertThatThrownBy(() -> publicApiService.getJobBySlug(100L, "missing"))
                .isInstanceOf(EntityNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("searchCandidates filtered — ADR-007 EP-1")
    class SearchCandidatesFiltered {

        @Test
        @DisplayName("forwards null filters when no params provided")
        void forwardsNullFiltersWhenAbsent() {
            Page<Profile> empty = new PageImpl<>(List.of());
            when(profileRepository.findSearchableCandidatesFiltered(
                isNull(), isNull(), isNull(), anyList(), eq(true), any(Pageable.class)))
                .thenReturn(empty);

            PageResponse<PublicApiCandidateResponse> result =
                publicApiService.searchCandidates(null, null, null, null, 0, 20);

            assertThat(result.items()).isEmpty();
            verify(profileRepository).findSearchableCandidatesFiltered(
                isNull(), isNull(), isNull(), anyList(), eq(true), any(Pageable.class));
        }

        @Test
        @DisplayName("normalizes skills to lowercase and bypasses skillsEmpty")
        void normalizesSkillsCsv() {
            Page<Profile> empty = new PageImpl<>(List.of());
            when(profileRepository.findSearchableCandidatesFiltered(
                eq("engineer"), isNull(), eq("EU"),
                eq(List.of("java", "kotlin")), eq(false), any(Pageable.class)))
                .thenReturn(empty);

            publicApiService.searchCandidates("engineer", null, "EU",
                List.of("Java", "KOTLIN"), 0, 20);

            verify(profileRepository).findSearchableCandidatesFiltered(
                eq("engineer"), isNull(), eq("EU"),
                eq(List.of("java", "kotlin")), eq(false), any(Pageable.class));
        }

        @Test
        @DisplayName("returns masked candidates without PII")
        void returnsMaskedProjection() {
            Profile p = buildProfile(7L, 100L);
            Page<Profile> page = new PageImpl<>(List.of(p));
            when(profileRepository.findSearchableCandidatesFiltered(
                any(), any(), any(), anyList(), anyBoolean(), any(Pageable.class)))
                .thenReturn(page);

            PageResponse<PublicApiCandidateResponse> result =
                publicApiService.searchCandidates(null, null, null, null, 0, 20);

            assertThat(result.items()).hasSize(1);
            PublicApiCandidateResponse first = result.items().get(0);
            assertThat(first.id()).isEqualTo(7L);
            assertThat(first.headline()).isEqualTo("Senior Java Engineer");
        }
    }

    @Nested
    @DisplayName("getSkillTaxonomy — ADR-007 EP-5")
    class GetSkillTaxonomy {

        private Skill buildSkill(String name, String category, List<String> tags) {
            Skill s = new Skill();
            s.setName(name);
            s.setCategory(category);
            s.setTags(tags);
            s.setIsActive(true);
            return s;
        }

        @Test
        @DisplayName("returns full taxonomy when category null")
        void returnsAllWhenCategoryNull() {
            when(skillRepository.findByIsActiveTrueOrderByName())
                .thenReturn(List.of(
                    buildSkill("Java", "Programming Languages", List.of("jvm")),
                    buildSkill("Python", "Programming Languages", null)));

            SkillTaxonomyResponse resp = publicApiService.getSkillTaxonomy(null);

            assertThat(resp.skills()).hasSize(2);
            assertThat(resp.skills().get(0).canonicalName()).isEqualTo("Java");
            assertThat(resp.skills().get(0).aliases()).containsExactly("jvm");
            assertThat(resp.skills().get(1).aliases()).isEmpty();
        }

        @Test
        @DisplayName("filters by category when provided")
        void filtersByCategory() {
            when(skillRepository.findByCategoryIgnoreCaseAndIsActiveTrueOrderByName("Cloud & DevOps"))
                .thenReturn(List.of(buildSkill("Docker", "Cloud & DevOps", null)));

            SkillTaxonomyResponse resp = publicApiService.getSkillTaxonomy("Cloud & DevOps");

            assertThat(resp.skills()).hasSize(1);
            assertThat(resp.skills().get(0).category()).isEqualTo("Cloud & DevOps");
        }

        @Test
        @DisplayName("blank category falls back to full list")
        void blankCategoryReturnsAll() {
            when(skillRepository.findByIsActiveTrueOrderByName())
                .thenReturn(List.of());

            SkillTaxonomyResponse resp = publicApiService.getSkillTaxonomy("   ");

            assertThat(resp.skills()).isEmpty();
            verify(skillRepository).findByIsActiveTrueOrderByName();
            verify(skillRepository, never())
                .findByCategoryIgnoreCaseAndIsActiveTrueOrderByName(anyString());
        }
    }

    @Nested
    @DisplayName("getCandidate — ADR-007 EP-7 walletBalanceAfter")
    class GetCandidateWalletBalance {

        @Test
        @DisplayName("populates walletBalanceAfter from wallet read post-debit")
        void surfacesBalanceAfterDebit() {
            Profile p = buildProfile(42L, 100L);
            when(profileRepository.findSearchableCandidateById(42L)).thenReturn(Optional.of(p));

            Map<String, Integer> costs = new HashMap<>();
            costs.put("CONTACT_REVEAL", 10);
            when(billingProperties.getCosts()).thenReturn(costs);

            CoinWallet wallet = new CoinWallet();
            wallet.setTenantId(100L);
            wallet.setBalance(240L);
            when(coinWalletService.getOrCreateWallet(100L)).thenReturn(wallet);

            User u = new User();
            u.setEmail("jane@example.com");
            when(userRepository.findById(500L)).thenReturn(Optional.of(u));

            PublicApiCandidateDetailResponse result =
                publicApiService.getCandidate(42L, principal);

            assertThat(result.walletBalanceAfter()).isEqualTo(240L);
            assertThat(result.email()).isEqualTo("jane@example.com");
            verify(coinWalletService).spend(eq(100L), eq(10), eq(RefType.CONTACT_REVEAL),
                eq("candidate:42"), anyString());
        }

        @Test
        @DisplayName("propagates InsufficientBalanceException without wallet read")
        void propagatesInsufficientBalance() {
            Profile p = buildProfile(42L, 100L);
            when(profileRepository.findSearchableCandidateById(42L)).thenReturn(Optional.of(p));
            when(billingProperties.getCosts()).thenReturn(Map.of("CONTACT_REVEAL", 10));

            doThrow(new InsufficientBalanceException(10, 3L))
                .when(coinWalletService).spend(anyLong(), anyInt(), any(), anyString(), anyString());

            assertThatThrownBy(() -> publicApiService.getCandidate(42L, principal))
                .isInstanceOf(InsufficientBalanceException.class);

            verify(coinWalletService, never()).getOrCreateWallet(anyLong());
        }

        @Test
        @DisplayName("returns 404 when candidate not searchable")
        void returns404ForUnknownCandidate() {
            when(profileRepository.findSearchableCandidateById(99L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> publicApiService.getCandidate(99L, principal))
                .isInstanceOf(EntityNotFoundException.class);
        }
    }
}
