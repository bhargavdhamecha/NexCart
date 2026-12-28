package com.nexcart.backend.product.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexcart.backend.common.exception.BadRequestException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * A plain JUnit test rather than the @SpringBootTest style dominant in this codebase: ProductFilter
 * is a pure function over its inputs, so a Spring context would add seconds of startup and cover
 * nothing extra. The cache-key behaviour asserted here is what stops one filter combination's
 * cached page being served for another's request.
 */
class ProductFilterTest {

	private static final Pageable PAGE = PageRequest.of(0, 20);
	private static final UUID ID_A = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
	private static final UUID ID_B = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

	@Test
	void cacheKeyDiffersForEveryFieldChange() {
		ProductFilter baseline = new ProductFilter(List.of(ID_A), "laptop", price(100), price(500));

		assertThat(List.of(
			baseline.cacheKey(PAGE),
			new ProductFilter(List.of(ID_B), "laptop", price(100), price(500)).cacheKey(PAGE),
			new ProductFilter(List.of(ID_A), "phone", price(100), price(500)).cacheKey(PAGE),
			new ProductFilter(List.of(ID_A), "laptop", price(101), price(500)).cacheKey(PAGE),
			new ProductFilter(List.of(ID_A), "laptop", price(100), price(501)).cacheKey(PAGE)))
			.doesNotHaveDuplicates();
	}

	@Test
	void cacheKeyDiffersForEveryPageableComponent() {
		ProductFilter filter = new ProductFilter(List.of(), null, null, null);

		assertThat(List.of(
			filter.cacheKey(PageRequest.of(0, 20)),
			filter.cacheKey(PageRequest.of(1, 20)),
			filter.cacheKey(PageRequest.of(0, 40)),
			filter.cacheKey(PageRequest.of(0, 20, ProductSort.PRICE_ASC.toSort())),
			filter.cacheKey(PageRequest.of(0, 20, ProductSort.PRICE_DESC.toSort()))))
			.doesNotHaveDuplicates();
	}

	@Test
	void cacheKeyIsStableAcrossCategoryIdOrderAndDuplicates() {
		String ordered = new ProductFilter(List.of(ID_A, ID_B), null, null, null).cacheKey(PAGE);
		String reversed = new ProductFilter(List.of(ID_B, ID_A), null, null, null).cacheKey(PAGE);
		String duplicated = new ProductFilter(List.of(ID_B, ID_A, ID_B), null, null, null).cacheKey(PAGE);

		assertThat(reversed).isEqualTo(ordered);
		assertThat(duplicated).isEqualTo(ordered);
	}

	@Test
	void cacheKeyIsStableAcrossBigDecimalScaleAndSearchCasing() {
		String plain = new ProductFilter(List.of(), "Laptop", new BigDecimal("1000"), null).cacheKey(PAGE);
		String scaled = new ProductFilter(List.of(), " laptop ", new BigDecimal("1000.00"), null).cacheKey(PAGE);

		assertThat(scaled).isEqualTo(plain);
	}

	@Test
	void blankSearchIsTreatedAsAbsent() {
		assertThat(new ProductFilter(List.of(), "   ", null, null).search()).isNull();
		assertThat(new ProductFilter(List.of(), "   ", null, null).searchPattern()).isNull();
		assertThat(new ProductFilter(List.of(), "   ", null, null).cacheKey(PAGE))
			.isEqualTo(new ProductFilter(List.of(), null, null, null).cacheKey(PAGE));
	}

	@Test
	void nullCategoryIdsBecomeAnEmptyListRatherThanNull() {
		ProductFilter filter = new ProductFilter(null, null, null, null);

		assertThat(filter.categoryIds()).isEmpty();
		assertThat(filter.filterByCategory()).isFalse();
	}

	// Free text can contain the '|' key separator. Without URL-encoding that component, a crafted
	// search term could shift the field boundaries and forge the key of a different filter tuple.
	@Test
	void cacheKeyCannotBeForgedByFreeText() {
		String forged = new ProductFilter(List.of(), "a|-|100|500", null, null).cacheKey(PAGE);
		String genuine = new ProductFilter(List.of(), "a", price(100), price(500)).cacheKey(PAGE);

		assertThat(forged).isNotEqualTo(genuine);
	}

	@Test
	void searchPatternEscapesWildcardsAndTheEscapeCharacter() {
		assertThat(new ProductFilter(List.of(), "50%", null, null).searchPattern()).isEqualTo("%50!%%");
		assertThat(new ProductFilter(List.of(), "a_c", null, null).searchPattern()).isEqualTo("%a!_c%");
		// The escape character itself must be escaped first, or "!%" would arrive as an escaped
		// wildcard rather than a literal '!' followed by one.
		assertThat(new ProductFilter(List.of(), "!", null, null).searchPattern()).isEqualTo("%!!%");
	}

	@Test
	void rejectsMinPriceGreaterThanMaxPrice() {
		assertThatThrownBy(() -> new ProductFilter(List.of(), null, price(500), price(100)))
			.isInstanceOf(BadRequestException.class)
			.hasMessageContaining("minPrice cannot be greater than maxPrice");
	}

	@Test
	void allowsMinPriceEqualToMaxPrice() {
		assertThat(new ProductFilter(List.of(), null, price(100), price(100)).minPrice())
			.isEqualByComparingTo(price(100));
	}

	// The mechanical guard that makes "you cannot add a filter without updating the cache key" real
	// rather than aspirational. If this fails, a new record component was added — represent it in
	// cacheKey() and then bump COMPONENT_COUNT.
	@Test
	void cacheKeyCoversEveryRecordComponent() {
		assertThat(ProductFilter.class.getRecordComponents())
			.as("A filter field was added — represent it in ProductFilter.cacheKey() and bump "
				+ "COMPONENT_COUNT, or cached pages for different filters will collide")
			.hasSize(ProductFilter.COMPONENT_COUNT);
	}

	private static BigDecimal price(int value) {
		return BigDecimal.valueOf(value);
	}
}
