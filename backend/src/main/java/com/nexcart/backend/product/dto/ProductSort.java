package com.nexcart.backend.product.dto;

import org.springframework.data.domain.Sort;

/**
 * The whitelist of sort orders the catalog endpoint accepts.
 *
 * <p>Exists because {@code Pageable}'s own {@code sort=} parameter is resolved straight against JPA
 * property names: an arbitrary client string reaches Spring Data as an entity property, and an
 * unknown one raises PropertyReferenceException (a 500 for what is really a bad request). Binding
 * the parameter to this enum instead means the controller can discard the incoming Sort entirely
 * and substitute one this server constructed — nothing client-supplied ever reaches the query.
 */
public enum ProductSort {

	/**
	 * No ranking signal exists yet (no sales, view or rating data), so this is newest-first today.
	 * Deliberately a separate constant from NEWEST rather than an alias, so the mapping can change
	 * once such a signal exists without invalidating every shared /products?sort=recommended link.
	 */
	RECOMMENDED(Sort.by(Sort.Direction.DESC, "createdAt")),
	NEWEST(Sort.by(Sort.Direction.DESC, "createdAt")),
	PRICE_ASC(Sort.by(Sort.Direction.ASC, "price")),
	PRICE_DESC(Sort.by(Sort.Direction.DESC, "price"));

	private final Sort sort;

	// Every order appends id ASC as a tiebreaker. Offset pagination over a non-total ordering (many
	// products share a price, and createdAt collides for rows inserted in the same batch) lets the
	// database break ties differently per query, so a row can repeat on the next page or be skipped
	// entirely. That matters more here than in a classic paged UI: the frontend uses infinite
	// scroll, so consecutive pages land in one visible list — a duplicate is a visibly duplicated
	// card, and @for's track expression throws on the repeated id.
	ProductSort(Sort sort) {
		this.sort = sort.and(Sort.by(Sort.Direction.ASC, "id"));
	}

	public Sort toSort() {
		return sort;
	}
}
