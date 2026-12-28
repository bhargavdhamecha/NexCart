import { Injectable } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { Product, ProductImage, ProductListResponse } from '../models/product.model';
import { environment } from '../../../environments/environment';

/** Mirrors the backend's ProductSort enum. Sent lowercase; the API accepts either case. */
export type ProductSortKey = 'recommended' | 'newest' | 'price_asc' | 'price_desc';

export interface ProductQuery {
  /** Repeated as one `categoryId` param per id — the API unions them. */
  categoryIds?: string[];
  search?: string;
  minPrice?: string | number;
  maxPrice?: string | number;
  page?: number;
  size?: number;
  sort?: ProductSortKey;
}

@Injectable({ providedIn: 'root' })
export class ProductService {
  constructor(private http: HttpClient) {}

  getProducts(query: ProductQuery = {}): Observable<ProductListResponse> {
    let params = new HttpParams()
      .set('page', query.page ?? 0)
      .set('size', query.size ?? 20);
    // append, not set: the API takes a repeated `categoryId` param for a multi-category filter,
    // and set() would keep only the last id.
    for (const categoryId of query.categoryIds ?? []) {
      params = params.append('categoryId', categoryId);
    }
    if (query.search) params = params.set('search', query.search);
    // != null rather than truthiness — minPrice=0 is a legitimate bound.
    if (query.minPrice != null) params = params.set('minPrice', query.minPrice);
    if (query.maxPrice != null) params = params.set('maxPrice', query.maxPrice);
    if (query.sort) params = params.set('sort', query.sort);

    return this.http.get<ProductListResponse>(`${environment.apiUrl}/products`, { params });
  }

  getProductById(id: string): Observable<Product> {
    return this.http.get<Product>(`${environment.apiUrl}/products/${id}`);
  }

  uploadProductImage(productId: string, file: File): Observable<ProductImage> {
    const formData = new FormData();
    formData.append('file', file);
    return this.http.post<ProductImage>(`${environment.apiUrl}/products/${productId}/images`, formData);
  }

  deleteProductImage(productId: string, imageId: string): Observable<void> {
    return this.http.delete<void>(`${environment.apiUrl}/products/${productId}/images/${imageId}`);
  }
}
