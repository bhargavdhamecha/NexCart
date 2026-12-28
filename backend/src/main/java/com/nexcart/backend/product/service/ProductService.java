package com.nexcart.backend.product.service;

import com.nexcart.backend.common.dto.PageResponse;
import com.nexcart.backend.product.dto.ProductCreateRequest;
import com.nexcart.backend.product.dto.ProductFilter;
import com.nexcart.backend.product.dto.ProductSummary;
import com.nexcart.backend.product.dto.ProductUpdateRequest;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface ProductService {

	/**
	 * Lists ACTIVE products matching the filter. The Pageable's Sort is expected to have been
	 * built from the ProductSort whitelist by the controller — this layer never sees a
	 * client-supplied sort property.
	 */
	PageResponse<ProductSummary> list(ProductFilter filter, Pageable pageable);

	/** Not filtered by status, so an admin can still inspect an INACTIVE (soft-deleted) product. */
	ProductSummary getById(UUID id);

	ProductSummary create(ProductCreateRequest request);

	ProductSummary update(UUID id, ProductUpdateRequest request);

	/** Soft delete: sets status = INACTIVE rather than removing the row. */
	void delete(UUID id);
}
