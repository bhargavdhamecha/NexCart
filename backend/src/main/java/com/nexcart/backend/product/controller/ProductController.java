package com.nexcart.backend.product.controller;

import com.nexcart.backend.common.dto.PageResponse;
import com.nexcart.backend.product.dto.ProductCreateRequest;
import com.nexcart.backend.product.dto.ProductFilter;
import com.nexcart.backend.product.dto.ProductSort;
import com.nexcart.backend.product.dto.ProductSummary;
import com.nexcart.backend.product.dto.ProductUpdateRequest;
import com.nexcart.backend.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// @Validated (class level) is what makes the @Size/@DecimalMin constraints on individual
// @RequestParams actually enforced — @Valid alone only covers @RequestBody objects. Violations
// surface as ConstraintViolationException, which GlobalExceptionHandler already maps to a 400.
@RestController
@RequestMapping("/api/v1/products")
@Validated
@RequiredArgsConstructor
public class ProductController {

	private final ProductService productService;

	// The wire name stays singular ("categoryId") while the Java type is a List: Spring binds
	// ?categoryId=a, ?categoryId=a&categoryId=b and ?categoryId=a,b all to it, so existing
	// single-category deep links keep working and no second parameter or alias-merging is needed.
	//
	// search is length-capped because it becomes part of a Redis cache key: unbounded distinct
	// search strings would otherwise grow the key space without limit. The 10-minute TTL and the
	// gateway's rate limit only bound the blast radius; the cap is the actual fix.
	@GetMapping
	public PageResponse<ProductSummary> list(
		@RequestParam(name = "categoryId", required = false) List<UUID> categoryIds,
		@RequestParam(required = false) @Size(max = 100, message = "search must be at most 100 characters")
			String search,
		@RequestParam(required = false) @DecimalMin(value = "0", message = "minPrice cannot be negative")
			BigDecimal minPrice,
		@RequestParam(required = false) @DecimalMin(value = "0", message = "maxPrice cannot be negative")
			BigDecimal maxPrice,
		@RequestParam(defaultValue = "RECOMMENDED") ProductSort sort,
		@PageableDefault(size = 20) Pageable pageable) {
		Pageable request = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort.toSort());
		return productService.list(new ProductFilter(categoryIds, search, minPrice, maxPrice), request);
	}

	@GetMapping("/{id}")
	public ProductSummary getById(@PathVariable UUID id) {
		return productService.getById(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProductSummary create(@Valid @RequestBody ProductCreateRequest request) {
		return productService.create(request);
	}

	@PutMapping("/{id}")
	public ProductSummary update(@PathVariable UUID id, @Valid @RequestBody ProductUpdateRequest request) {
		return productService.update(id, request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable UUID id) {
		productService.delete(id);
	}
}
