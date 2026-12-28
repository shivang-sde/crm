package com.shivang.crm.shared.sort;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class ListSortingTest {

    private static final Set<String> ALLOWED = ListSorting.sortable("name", "createdAt");

    @Test
    void defaultsToNewestFirstWithIdTiebreaker() {
        Sort sort = ListSorting.resolve(null, null, ALLOWED);
        assertEquals(2, sort.stream().count());
        assertEquals("createdAt", sort.getOrderFor("createdAt").getProperty());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("createdAt").getDirection());
        assertEquals("id", sort.getOrderFor("id").getProperty());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("id").getDirection());
    }

    @Test
    void parsesCommaFormatAndDimensionFormat() {
        Sort csv = ListSorting.resolve("name,asc", null, ALLOWED);
        assertEquals(Sort.Direction.ASC, csv.getOrderFor("name").getDirection());
        assertEquals(Sort.Direction.DESC, csv.getOrderFor("id").getDirection());

        Sort separate = ListSorting.resolve("name", "asc", ALLOWED);
        assertEquals(Sort.Direction.ASC, separate.getOrderFor("name").getDirection());
        assertEquals(Sort.Direction.DESC, separate.getOrderFor("id").getDirection());
        assertEquals(csv, separate);
    }

    @Test
    void explicitCreatedAtAscDoesNotKeepDescDefault() {
        Sort sort = ListSorting.resolve("createdAt,asc", null, ALLOWED);
        assertEquals(Sort.Direction.ASC, sort.getOrderFor("createdAt").getDirection());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("id").getDirection());
    }

    @Test
    void unknownFieldFallsBackToDefault() {
        assertEquals(ListSorting.newestFirst(), ListSorting.resolve("secret;drop", "asc", ALLOWED));
    }

    @Test
    void explicitIdSortIsNotDuplicated() {
        Sort sort = ListSorting.resolve("id,asc", null, ALLOWED);
        assertEquals(1, sort.stream().count());
        assertEquals(Sort.Direction.ASC, sort.getOrderFor("id").getDirection());
    }

    @Test
    void normalizesUnsortedPageableToDefault() {
        Pageable normalized = ListSorting.normalize(PageRequest.of(2, 10), ALLOWED);
        assertEquals(2, normalized.getPageNumber());
        assertEquals(10, normalized.getPageSize());
        assertEquals(ListSorting.newestFirst(), normalized.getSort());
    }

    @Test
    void normalizesExplicitPageableAndAppendsIdTiebreaker() {
        Pageable normalized = ListSorting.normalize(
                PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "name")), ALLOWED);
        assertEquals(Sort.Direction.ASC, normalized.getSort().getOrderFor("name").getDirection());
        assertEquals(Sort.Direction.DESC, normalized.getSort().getOrderFor("id").getDirection());
    }

    @Test
    void invalidPageableFieldFallsBackToDefault() {
        Pageable normalized = ListSorting.normalize(
                PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "unknown")), ALLOWED);
        assertEquals(ListSorting.newestFirst(), normalized.getSort());
    }
}
