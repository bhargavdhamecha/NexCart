package com.nexcart.backend.config;

import com.nexcart.backend.product.dto.ProductSort;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;

/**
 * Request-parameter converters for enums that appear in public URLs.
 *
 * <p>Spring MVC's built-in String-to-enum converter is {@code Enum.valueOf} and therefore
 * case-sensitive: {@code ?sort=price_asc} fails to bind while {@code ?sort=PRICE_ASC} succeeds.
 * Spring Boot does ship a lenient converter factory, but only inside ApplicationConversionService
 * (which backs configuration-property binding) — the MVC conversion service does not include it.
 * Confirmed empirically here: without this bean the sort tests in ProductIntegrationTest 400.
 *
 * <p>A plain {@code Converter} bean is enough — WebMvcAutoConfiguration's addFormatters calls
 * {@code ApplicationConversionService.addBeans}, which registers every Converter bean in the
 * context, so no WebMvcConfigurer is needed.
 *
 * <p>Worth keeping the lowercase form working rather than just sending PRICE_ASC from the client:
 * these query strings end up in URLs users copy and share.
 */
@Configuration
public class WebConversionConfig {

	@Bean
	public Converter<String, ProductSort> productSortConverter() {
		return new ProductSortConverter();
	}

	// Deliberately a named class rather than a lambda: Spring resolves a Converter's source and
	// target types by reflecting on its generic interface, and a lambda erases them —
	// registration fails outright with "Unable to determine source type <S> and target type <T>".
	static class ProductSortConverter implements Converter<String, ProductSort> {

		@Override
		public ProductSort convert(String source) {
			// An unrecognised value throws IllegalArgumentException, which Spring wraps in
			// MethodArgumentTypeMismatchException — mapped to a 400 by GlobalExceptionHandler
			// rather than reaching the query or falling through to the catch-all 500.
			return ProductSort.valueOf(source.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
		}
	}
}
