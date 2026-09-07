package com.interviewme.mapper;

import com.interviewme.dto.company.CompanyProfileDto;
import com.interviewme.dto.company.CompanyUpdateRequest;
import com.interviewme.model.Company;

public class CompanyMapper {

    public static CompanyProfileDto toProfileDto(Company company) {
        return toProfileDto(company, null);
    }

    /**
     * Wave 30 — overload carrying the slugFrozen flag computed by the
     * service layer. Keep the no-arg version for callers that don't
     * track freeze state (back-compat).
     */
    public static CompanyProfileDto toProfileDto(Company company, Boolean slugFrozen) {
        return new CompanyProfileDto(
            company.getId(),
            company.getName(),
            company.getCnpj(),
            company.getWebsite(),
            company.getSector(),
            company.getSize(),
            company.getDescription(),
            company.getLogoUrl(),
            company.getCountry(),
            company.getCity(),
            company.getCountries(),
            company.getActive(),
            company.getCreatedAt(),
            company.getUpdatedAt(),
            company.getBrandColor(),
            company.getHeroImageUrl(),
            company.getTagline(),
            company.getAgentName(),
            company.getSlug(),
            slugFrozen,
            company.getCountryIso2(),
            company.getAdmin1Code(),
            company.getCityGeonamesId(),
            company.getLatitude(),
            company.getLongitude()
        );
    }

    public static void updateEntity(Company company, CompanyUpdateRequest request) {
        company.setName(request.name());
        company.setCnpj(request.cnpj());
        company.setWebsite(request.website());
        company.setSector(request.sector());
        company.setSize(request.size());
        company.setDescription(request.description());
        company.setLogoUrl(request.logoUrl());
        company.setCountry(request.country());
        company.setCity(request.city());
        if (request.countries() != null) {
            company.setCountries(request.countries());
        }
        // Wave 27 branding fields — null is treated as "no change" only for
        // backward compatibility with clients that don't send the field; an
        // explicit empty string clears the value (e.g. user removes branding).
        if (request.brandColor() != null) {
            company.setBrandColor(blankToNull(request.brandColor()));
        }
        if (request.heroImageUrl() != null) {
            company.setHeroImageUrl(blankToNull(request.heroImageUrl()));
        }
        if (request.tagline() != null) {
            company.setTagline(blankToNull(request.tagline()));
        }
        if (request.agentName() != null) {
            company.setAgentName(blankToNull(request.agentName()));
        }
        // Wave 30 — slug change. CompanyService enforces the freeze check
        // BEFORE calling this mapper, so by the time we land here the
        // change is allowed.
        if (request.slug() != null && !request.slug().isBlank()) {
            company.setSlug(request.slug());
        }
        // Wave 30 — structured location fields.
        if (request.countryIso2() != null) {
            company.setCountryIso2(blankToNull(request.countryIso2()));
        }
        if (request.admin1Code() != null) {
            company.setAdmin1Code(blankToNull(request.admin1Code()));
        }
        if (request.cityGeonamesId() != null) {
            company.setCityGeonamesId(request.cityGeonamesId());
        }
        if (request.latitude() != null) {
            company.setLatitude(request.latitude());
        }
        if (request.longitude() != null) {
            company.setLongitude(request.longitude());
        }
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }
}
