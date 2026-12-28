package com.nexcart.backend.product.dto;

import com.nexcart.backend.common.exception.BadRequestException;
import com.nexcart.backend.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Pageable;

/**
 * The catalog list's filter criteria, and the single source of its cache key.
 *
 * <p>Bundling the criteria into one value object is not just tidiness. The cache key used to be a
 * hand-written SpEL string on ProductCatalogCacheImpl's {@code @Cacheable} that restated the
 * parameter list; adding a filter without also editing that string produced no error, just cached
 * pages served across different filter combinations — one filter's results returned for another's
 * request. Deriving the key from the same object the query is built from removes that possibility
 * structurally, and ProductFilterTest pins it with a record-component count check.
 *
 * <p>The constructor canonicalizes rather than merely storing: equivalent requests must produce
 * one cache entry, not several. Note that every filter dimension multiplies the key space, so the
 * productList hit rate falls as filters are added — an argument for canonicalizing aggressively
 * and for not adding low-value filter dimensions casually.
 */
public record ProductFilter(
	List<UUID> categoryIds,
	String search,
	BigDecimal minPrice,
	BigDecimal maxPrice) {

	/** Guarded by ProductFilterTest — bump it only together with a new cacheKey() component. */
	static final int COMPONENT_COUNT = 4;

	// Marker for an absent component. Distinct from an empty string so a blank search and a null
	// one cannot produce the same key as each other by accident.
	private static final String ABSENT = "-";

	public ProductFilter {
		categoryIds = categoryIds == null ? List.of()
			: categoryIds.stream()
				.filter(Objects::nonNull)
				.distinct()
				.sorted(Comparator.comparing(UUID::toString))
				.toList();
		search = (search == null || search.isBlank()) ? null : search.trim().toLowerCase(Locale.ROOT);
		// stripTrailingZeros so ?minPrice=1000 and ?minPrice=1000.00 share one cache entry. Applied
		// after the null check because BigDecimal has no null-safe variant.
		minPrice = minPrice == null ? null : minPrice.stripTrailingZeros();
		maxPrice = maxPrice == null ? null : maxPrice.stripTrailingZeros();
		if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
			throw new BadRequestException(ErrorCode.VALIDATION_FAILED,
				"minPrice cannot be greater than maxPrice");
		}
	}

	/**
	 * Whether a category restriction is active. The repository query takes this as its own
	 * parameter rather than testing the list in JPQL — see ProductRepository.search.
	 */
	public boolean filterByCategory() {
		return !categoryIds.isEmpty();
	}

	/**
	 * The already-lowercased, "%"-wrapped, LIKE-escaped pattern the repository binds directly, or
	 * null when no search is active. Built here rather than in JPQL for the Postgres type-inference
	 * reason documented on ProductRepository.search.
	 */
	public String searchPattern() {
		return search == null ? null : "%" + escapeLike(search) + "%";
	}

	/**
	 * The cache key for one page of results under this filter.
	 *
	 * <p>Returns a String deliberately: RedisCacheConfiguration serializes cache keys with
	 * StringRedisSerializer, so the value produced here must actually be a String rather than an
	 * object that happens to be convertible. Assembled in Java rather than SpEL because SpEL's
	 * null handling here was a repeated source of bugs (its reflective overload resolution can
	 * pick String.valueOf(char[]) for a null argument and then NPE reading the "array" length).
	 */
	public String cacheKey(Pageable pageable) {
		return String.join("|",
			categoryIds.isEmpty() ? ABSENT
				: categoryIds.stream().map(UUID::toString).collect(Collectors.joining(",")),
			// URL-encoded because search is free text and '|' is the field separator: without
			// encoding, a crafted search term can shift the field boundaries and collide with the
			// key of a genuinely different filter combination.
			search == null ? ABSENT : URLEncoder.encode(search, StandardCharsets.UTF_8),
			// toPlainString, not toString: BigDecimal switches to scientific notation for some
			// scales, so two equal values could otherwise render as different key components.
			minPrice == null ? ABSENT : minPrice.toPlainString(),
			maxPrice == null ? ABSENT : maxPrice.toPlainString(),
			String.valueOf(pageable.getPageNumber()),
			String.valueOf(pageable.getPageSize()),
			pageable.getSort().toString());
	}

	// '!' as the escape character rather than the conventional '\': the pattern passes through a
	// Java text block and a JPQL string literal before Postgres sees it, and '\' means something
	// different at each layer depending on standard_conforming_strings. The escape character
	// itself has to be escaped first, or "!%" would arrive as an escaped '%' rather than a
	// literal '!' followed by a wildcard.
	private static String escapeLike(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}
}
