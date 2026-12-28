package com.nexcart.backend.product.repository;

import com.nexcart.backend.product.domain.Product;
import com.nexcart.backend.product.domain.ProductStatus;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, UUID> {

	// The only JPQL query in the codebase: four independent optional filters (status is always
	// applied; category/price/search are optional) can't be expressed cleanly via derived method
	// names without an explosion of method variants. Still deliberately no Specification API and no
	// full-text search engine, per context.md's guidance to prefer simple architecture and avoid
	// Elasticsearch early — at four dimensions a readable query block beats a Criteria builder, and
	// a reviewer can see exactly what SQL runs.
	//
	// searchPattern is the caller's already-lowercased, "%"-wrapped, LIKE-escaped value (see
	// ProductFilter) rather than being built here with LOWER(CONCAT('%', :search, '%')) — Postgres
	// can't infer a type for CONCAT's :search argument when it's bound null (the common
	// short-circuit case), and defaults it to bytea, breaking LOWER(bytea). The scalar :minPrice /
	// :maxPrice guards below don't need the same treatment: they're declared BigDecimal on the
	// method signature, so Hibernate binds setNull(idx, NUMERIC) and Postgres knows the type.
	//
	// ESCAPE '!' makes '%' and '_' literal in user input. Without it, searching for "50%" matches
	// the entire catalog.
	//
	// The category filter takes a separate :filterByCategory flag instead of the
	// "(:param IS NULL OR ...)" idiom used for the scalars: Spring Data rejects a null collection
	// binding outright (InvalidDataAccessApiUsageException), and "IN ()" isn't valid SQL either. The
	// flag short-circuits in SQL so the in-list is never evaluated when no category is selected;
	// Hibernate renders the empty collection as "in (null)", which is harmless but never reached.
	// If a future Hibernate upgrade ever rejects an empty in-list outright, the one-line fix is to
	// pass a sentinel List.of(new UUID(0, 0)) when filterByCategory is false.
	//
	// JOIN FETCH on the category avoids a select per distinct category per page when
	// ProductCatalogEntry.from() maps the LAZY association. Safe to combine with Pageable ONLY
	// because the explicit countQuery below is supplied and this is a to-one association — a
	// to-many JOIN FETCH would force Hibernate to paginate in memory.
	@Query(value = """
		SELECT p FROM Product p
		JOIN FETCH p.category c
		WHERE p.status = :status
		  AND (:filterByCategory = FALSE OR c.id IN :categoryIds)
		  AND (:minPrice IS NULL OR p.price >= :minPrice)
		  AND (:maxPrice IS NULL OR p.price <= :maxPrice)
		  AND (:searchPattern IS NULL OR LOWER(p.title) LIKE :searchPattern ESCAPE '!')
		""",
		countQuery = """
		SELECT COUNT(p) FROM Product p
		JOIN p.category c
		WHERE p.status = :status
		  AND (:filterByCategory = FALSE OR c.id IN :categoryIds)
		  AND (:minPrice IS NULL OR p.price >= :minPrice)
		  AND (:maxPrice IS NULL OR p.price <= :maxPrice)
		  AND (:searchPattern IS NULL OR LOWER(p.title) LIKE :searchPattern ESCAPE '!')
		""")
	Page<Product> search(@Param("status") ProductStatus status,
		@Param("filterByCategory") boolean filterByCategory,
		@Param("categoryIds") Collection<UUID> categoryIds,
		@Param("minPrice") BigDecimal minPrice,
		@Param("maxPrice") BigDecimal maxPrice,
		@Param("searchPattern") String searchPattern,
		Pageable pageable);
}
