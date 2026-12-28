package com.shivang.crm.shared.sort;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Shared list ordering: newest first ({@code createdAt DESC, id DESC}) by default
 * and a deterministic {@code id DESC} tiebreaker for explicit sorts.
 */
public final class ListSorting {

    private static final Sort NEWEST_FIRST = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id"));

    private ListSorting() {
    }

    public static Sort newestFirst() {
        return NEWEST_FIRST;
    }

    /** Base sortable fields shared by every {@code BaseEntity}. */
    public static Set<String> sortable(String... extraFields) {
        Set<String> fields = new LinkedHashSet<>(List.of("createdAt", "updatedAt", "id"));
        fields.addAll(List.of(extraFields));
        return Collections.unmodifiableSet(fields);
    }

    /**
     * Resolves either {@code sort=field,dir} or {@code sort=field} + {@code direction}.
     * Unknown or blank fields fall back to the default newest-first order.
     */
    public static Sort resolve(String sort, String direction, Set<String> allowedFields) {
        if (sort == null || sort.isBlank()) {
            return NEWEST_FIRST;
        }
        String field = sort.trim();
        String dir = direction;
        int comma = field.indexOf(',');
        if (comma >= 0) {
            if (dir == null || dir.isBlank()) {
                dir = field.substring(comma + 1).trim();
            }
            field = field.substring(0, comma).trim();
        }
        if (field.isEmpty() || !allowedFields.contains(field)) {
            return NEWEST_FIRST;
        }
        Sort.Direction sortDirection = "asc".equalsIgnoreCase(dir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return withTiebreaker(Sort.by(sortDirection, field));
    }

    public static Sort resolve(String sort, Set<String> allowedFields) {
        return resolve(sort, null, allowedFields);
    }

    /** Normalizes a Spring Data pageable without dropping the explicit sort selection. */
    public static Pageable normalize(Pageable pageable, Set<String> allowedFields) {
        if (pageable == null) {
            return PageRequest.of(0, 20, NEWEST_FIRST);
        }
        Sort sort = pageable.getSort();
        if (sort.isUnsorted()) {
            return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_FIRST);
        }
        List<Sort.Order> orders = new ArrayList<>();
        for (Sort.Order order : sort) {
            if (allowedFields.contains(order.getProperty())) {
                orders.add(order);
            }
        }
        if (orders.isEmpty()) {
            return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_FIRST);
        }
        boolean hasId = orders.stream().anyMatch(order -> "id".equals(order.getProperty()));
        if (!hasId) {
            orders.add(Sort.Order.desc("id"));
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(orders));
    }

    public static PageRequest pageRequest(int page, int size, String sort, String direction, Set<String> allowedFields) {
        return PageRequest.of(Math.max(0, page), Math.max(1, size), resolve(sort, direction, allowedFields));
    }

    private static Sort withTiebreaker(Sort sort) {
        if (sort.getOrderFor("id") != null) {
            return sort;
        }
        return sort.and(Sort.by(Sort.Order.desc("id")));
    }
}
