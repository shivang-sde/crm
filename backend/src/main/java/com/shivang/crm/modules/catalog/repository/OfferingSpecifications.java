package com.shivang.crm.modules.catalog.repository;

import java.util.UUID;
import java.util.List;

import org.springframework.data.jpa.domain.Specification;

import com.shivang.crm.modules.catalog.entity.Offering;
import com.shivang.crm.modules.catalog.enums.BillingType;
import com.shivang.crm.modules.catalog.enums.OfferingType;

import jakarta.persistence.criteria.Predicate;

public final class OfferingSpecifications {

    private OfferingSpecifications() {
    }

    public static Specification<Offering> byTenantId(UUID tenantId) {
        return (root, query, cb) -> cb.equal(root.get("tenantId"), tenantId);
    }

    public static Specification<Offering> notDeleted() {
        return (root, query, cb) -> cb.isFalse(root.get("deleted"));
    }

    public static Specification<Offering> search(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String pattern = "%" + search.trim().toLowerCase() + "%";
        return (root, query, cb) -> {
            Predicate name = cb.like(cb.lower(root.get("name")), pattern);
            Predicate code = cb.like(cb.lower(root.get("code")), pattern);
            Predicate description = cb.like(cb.lower(root.get("description")), pattern);
            return cb.or(name, code, description);
        };
    }

    public static Specification<Offering> byOfferingType(OfferingType offeringType) {
        if (offeringType == null) {
            return null;
        }
        return (root, query, cb) -> cb.equal(root.get("offeringType"), offeringType);
    }

    public static Specification<Offering> byBillingType(BillingType billingType) {
        if (billingType == null) {
            return null;
        }
        return (root, query, cb) -> cb.equal(root.get("billingType"), billingType);
    }

    public static Specification<Offering> byActive(Boolean active) {
        if (active == null) {
            return null;
        }
        return (root, query, cb) -> cb.equal(root.get("active"), active);
    }

    public static Specification<Offering> byOwnerUserId(UUID ownerUserId) {
        if (ownerUserId == null) {
            return null;
        }
        return (root, query, cb) -> cb.equal(root.get("ownerId"), ownerUserId);
    }

    public static Specification<Offering> visibleToUser(
            String scope,
            UUID userId,
            List<UUID> teamUserIds) {
        return (root, query, cb) -> switch (scope) {
            case "ALL" -> cb.conjunction();
            case "TEAM" -> cb.or(
                    root.get("ownerId").in(teamUserIds),
                    cb.equal(root.get("ownerId"), userId),
                    cb.equal(root.get("createdBy"), userId));
            case "OWN" -> cb.or(
                    cb.equal(root.get("ownerId"), userId),
                    cb.equal(root.get("createdBy"), userId));
            default -> cb.disjunction();
        };
    }

    public static Specification<Offering> buildSpecification(UUID tenantId, String search, OfferingType offeringType,
            BillingType billingType, Boolean active, UUID ownerUserId,
            String accessScope, UUID currentUserId, List<UUID> teamUserIds) {
        Specification<Offering> spec = Specification.where(byTenantId(tenantId)).and(notDeleted());
        spec = spec.and(visibleToUser(accessScope, currentUserId, teamUserIds));
        Specification<Offering> searchSpec = search(search);
        Specification<Offering> typeSpec = byOfferingType(offeringType);
        Specification<Offering> billingSpec = byBillingType(billingType);
        Specification<Offering> activeSpec = byActive(active);
        Specification<Offering> ownerSpec = byOwnerUserId(ownerUserId);

        if (searchSpec != null) {
            spec = spec.and(searchSpec);
        }
        if (typeSpec != null) {
            spec = spec.and(typeSpec);
        }
        if (billingSpec != null) {
            spec = spec.and(billingSpec);
        }
        if (activeSpec != null) {
            spec = spec.and(activeSpec);
        }
        if (ownerSpec != null) {
            spec = spec.and(ownerSpec);
        }
        return spec;
    }
}
