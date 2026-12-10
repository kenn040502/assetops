package com.portfolio.assetops.common;

import java.util.Locale;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Builds {@link Pageable}s from untrusted request parameters. Page size defaults to 20 and is
 * capped at 100; sorting is restricted to an explicit allowlist so clients cannot sort on
 * arbitrary (possibly sensitive or unindexed) columns. Invalid input is a 400, not a silent fix.
 */
public final class PageRequests {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    private PageRequests() {
    }

    /**
     * @param page          zero-based page index, {@code null} for 0
     * @param size          page size, {@code null} for {@value #DEFAULT_SIZE}
     * @param sort          {@code "field"} or {@code "field,asc|desc"}, {@code null} for the default
     * @param allowedFields sortable property names
     * @param defaultSort   used when {@code sort} is blank
     */
    public static Pageable of(Integer page, Integer size, String sort, Set<String> allowedFields, Sort defaultSort) {
        int pageIndex = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageIndex < 0) {
            throw new BusinessRuleException("page", "must be zero or greater");
        }
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new BusinessRuleException("size", "must be between 1 and " + MAX_SIZE);
        }
        return PageRequest.of(pageIndex, pageSize, parseSort(sort, allowedFields, defaultSort));
    }

    static Sort parseSort(String sort, Set<String> allowedFields, Sort defaultSort) {
        if (sort == null || sort.isBlank()) {
            return defaultSort;
        }
        String[] parts = sort.split(",");
        String field = parts[0].strip();
        if (!allowedFields.contains(field) || parts.length > 2) {
            throw new BusinessRuleException("sort", "must be one of " + allowedFields + " optionally followed by ,asc or ,desc");
        }
        Sort.Direction direction = Sort.Direction.ASC;
        if (parts.length == 2) {
            direction = switch (parts[1].strip().toLowerCase(Locale.ROOT)) {
                case "asc" -> Sort.Direction.ASC;
                case "desc" -> Sort.Direction.DESC;
                default -> throw new BusinessRuleException("sort", "direction must be asc or desc");
            };
        }
        // Secondary key on id keeps paging stable when the primary key has duplicates.
        return Sort.by(direction, field).and(Sort.by("id"));
    }
}
