package com.nexcart.backend.product.service;

import com.nexcart.backend.common.dto.PageResponse;
import com.nexcart.backend.common.exception.NotFoundException;
import com.nexcart.backend.product.domain.Product;
import com.nexcart.backend.product.domain.ProductStatus;
import com.nexcart.backend.product.dto.ProductCatalogEntry;
import com.nexcart.backend.product.dto.ProductFilter;
import com.nexcart.backend.product.dto.ProductImageSummary;
import com.nexcart.backend.product.repository.ProductRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProductCatalogCacheImpl implements ProductCatalogCache {

	private final ProductRepository productRepository;
	private final ProductImageService productImageService;

	// Explicit String keys throughout, deliberately not relying on Spring's default key
	// generator (a SimpleKey built from the raw parameters) — RedisCacheConfiguration is set up
	// to serialize cache keys with StringRedisSerializer, so the key value produced here must
	// always actually be a String, not an object we're hoping gets converted correctly.
	//
	// The list key is delegated to ProductFilter.cacheKey rather than assembled in SpEL here. It
	// used to be a SpEL expression restating every filter parameter, which meant adding a filter
	// without editing that string silently served one filter combination's cached page for
	// another's request. Keeping the key next to the fields it derives from makes that a
	// compile-and-test-visible change instead of a silent one, and moves the null handling into
	// Java — SpEL's reflective overload resolution for a null argument to String.valueOf can pick
	// valueOf(char[]) and then NPE reading the "array" length, which was hit for real here.
	@Override
	@Transactional(readOnly = true)
	@Cacheable(cacheNames = "productList", key = "#filter.cacheKey(#pageable)")
	public PageResponse<ProductCatalogEntry> getPage(ProductFilter filter, Pageable pageable) {
		Page<Product> page = productRepository.search(ProductStatus.ACTIVE, filter.filterByCategory(),
			filter.categoryIds(), filter.minPrice(), filter.maxPrice(), filter.searchPattern(), pageable);

		List<UUID> productIds = page.getContent().stream().map(Product::getId).toList();
		Map<UUID, List<ProductImageSummary>> imagesByProductId = productImageService.listByProducts(productIds);

		return PageResponse.from(page.map(product ->
			ProductCatalogEntry.from(product, imagesByProductId.getOrDefault(product.getId(), List.of()))));
	}

	@Override
	@Transactional(readOnly = true)
	@Cacheable(cacheNames = "productDetail", key = "#productId.toString()")
	public ProductCatalogEntry getEntry(UUID productId) {
		Product product = productRepository.findById(productId)
			.orElseThrow(() -> NotFoundException.product(productId));
		return ProductCatalogEntry.from(product, productImageService.listByProduct(productId));
	}
}
