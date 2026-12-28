import {
  Component,
  DestroyRef,
  ElementRef,
  NgZone,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { ActivatedRoute, Params, Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { toObservable, toSignal, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Subject, merge, of } from 'rxjs';
import { catchError, debounceTime, distinctUntilChanged, filter, map, switchMap, tap } from 'rxjs/operators';
import { ProductQuery, ProductService, ProductSortKey } from '../../core/services/product.service';
import { CategoryService } from '../../core/services/category.service';
import { CartService } from '../../core/services/cart.service';
import { ToastService } from '../../core/services/toast.service';
import { ProductCardComponent } from '../../shared/components/product-card/product-card.component';
import { Product } from '../../core/models/product.model';
import { Category } from '../../core/models/category.model';

const PAGE_SIZE = 20;

type PriceBucketKey = 'any' | 'under1000' | '1000to10000' | 'above10000';

// Disjoint by construction: prices are stored with 2 decimal places and the API's bounds are
// inclusive, so ending a bucket at .99 keeps a product priced exactly 1000 out of both "under
// 1,000" and the next bucket at once.
const PRICE_BUCKETS: Record<PriceBucketKey, { min: string | null; max: string | null }> = {
  any: { min: null, max: null },
  under1000: { min: null, max: '999.99' },
  '1000to10000': { min: '1000', max: '9999.99' },
  above10000: { min: '10000', max: null },
};

const SORT_OPTIONS: { key: ProductSortKey; label: string }[] = [
  { key: 'recommended', label: 'Recommended' },
  { key: 'newest', label: 'Newest first' },
  { key: 'price_asc', label: 'Price: Low to High' },
  { key: 'price_desc', label: 'Price: High to Low' },
];

const SORT_KEYS = SORT_OPTIONS.map((option) => option.key);

/** One fetch request: which filters, which page, and whether it extends or replaces the list. */
interface PageRequest {
  query: ProductQuery;
  page: number;
  append: boolean;
}

function sameFilters(a: ProductQuery, b: ProductQuery): boolean {
  return (
    a.search === b.search &&
    a.minPrice === b.minPrice &&
    a.maxPrice === b.maxPrice &&
    a.sort === b.sort &&
    (a.categoryIds ?? []).join(',') === (b.categoryIds ?? []).join(',')
  );
}

@Component({
  selector: 'app-products',
  standalone: true,
  imports: [ProductCardComponent],
  template: `
    <div class="container page-wrap">
      <div class="breadcrumb">Home / Products</div>
      <div class="section-head">
        <div>
          <h2>Explore products</h2>
          <p>Browse by category. Shop by budget.</p>
        </div>
      </div>

      <div class="products-layout">
        <!-- Filter panel. Every control writes to the URL; nothing is filtered client-side. -->
        <aside class="panel filter-panel">
          <div class="filter-head">
            <h3>Filters</h3>
            @if (hasActiveFilters()) {
              <button class="link-btn" (click)="onClearAll()">Clear all</button>
            }
          </div>

          <div class="filter-group">
            <h4>Search</h4>
            <input
              class="search-field"
              type="search"
              [value]="searchInput()"
              (input)="onSearchInput($any($event.target).value)"
              placeholder="Search products"
              aria-label="Search products"
            >
          </div>

          <div class="filter-group">
            <h4>Category</h4>
            @for (category of categories(); track category.id) {
              <label>
                <input
                  type="checkbox"
                  [checked]="isCategorySelected(category.id)"
                  (change)="onToggleCategory(category.id, $any($event.target).checked)"
                >
                {{ category.name }}
              </label>
            } @empty {
              <p class="small muted-note">No categories available.</p>
            }
          </div>

          <div class="filter-group">
            <h4>Price</h4>
            @for (bucket of priceBucketOptions; track bucket.key) {
              <label>
                <input
                  type="radio"
                  name="price"
                  [checked]="priceBucket() === bucket.key"
                  (change)="onPriceBucket(bucket.key)"
                >
                {{ bucket.label }}
              </label>
            }
          </div>
        </aside>

        <!-- Products grid -->
        <div>
          <div class="toolbar">
            <div class="small">
              @if (loading()) {
                Loading products…
              } @else {
                Showing <strong>{{ items().length }}</strong> of <strong>{{ total() }}</strong> products
              }
            </div>
            <select
              id="sort-select"
              class="sort-select"
              aria-label="Sort products"
              [value]="sortKey()"
              (change)="onSort($any($event.target).value)"
            >
              @for (option of sortOptions; track option.key) {
                <option [value]="option.key">{{ option.label }}</option>
              }
            </select>
          </div>

          @if (loading()) {
            <div class="panel loading-state">
              <div class="loading-spinner">⌛</div>
              <p>Loading products...</p>
            </div>
          } @else if (error() && !items().length) {
            <div class="panel loading-state">
              <div class="loading-spinner">⚠️</div>
              <p>{{ error() }}</p>
              <button class="primary-btn" (click)="onRetry()">Try again</button>
            </div>
          } @else {
            <div class="grid">
              @for (product of items(); track product.productId) {
                <app-product-card
                  [product]="product"
                  (addToCart)="onAddToCart($event)"
                />
              } @empty {
                <div class="empty-state">
                  <div class="empty-icon">🔍</div>
                  @if (hasActiveFilters()) {
                    <h3>No products match these filters</h3>
                    <p class="small">Try widening your search or price range.</p>
                    <button class="secondary-btn" (click)="onClearAll()">Clear all filters</button>
                  } @else {
                    <h3>No products yet</h3>
                    <p class="small">Check back soon.</p>
                  }
                </div>
              }
            </div>

            @if (items().length) {
              <div class="list-footer">
                @if (error()) {
                  <!-- A failed "load more" keeps everything already loaded on screen. -->
                  <p class="small">{{ error() }}</p>
                  <button class="secondary-btn" (click)="onRetry()">Try again</button>
                } @else if (hasMore()) {
                  <!-- The sentinel drives automatic loading; the button is the keyboard-reachable
                       equivalent and the fallback when IntersectionObserver never fires. -->
                  <div #sentinel class="sentinel" aria-hidden="true"></div>
                  @if (loadingMore()) {
                    <p class="small">⌛ Loading more…</p>
                  } @else {
                    <button class="secondary-btn" (click)="onLoadMore()">Load more</button>
                  }
                } @else {
                  <p class="small">That's all {{ total() }} product{{ total() === 1 ? '' : 's' }}.</p>
                }
              </div>
            }
          }
        </div>
      </div>
    </div>
  `,
  styles: [`
    .products-layout {
      display: grid;
      grid-template-columns: 240px 1fr;
      gap: 22px;
    }
    .filter-panel {
      padding: 20px;
      height: max-content;
      position: sticky;
      top: 98px;
    }
    .filter-head {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: 10px;
    }
    .filter-head h3 { margin: 0; }
    .filter-group {
      padding: 16px 0;
      border-bottom: 1px solid var(--line);
    }
    .filter-group:last-child { border-bottom: 0; }
    .filter-group h4 { margin: 0 0 12px; color: var(--text); }
    .filter-group label {
      display: flex;
      gap: 8px;
      align-items: center;
      margin: 10px 0;
      color: var(--muted);
      font-size: 14px;
      cursor: pointer;
    }
    .filter-group input[type="checkbox"],
    .filter-group input[type="radio"] {
      accent-color: var(--brand);
      width: 16px;
      height: 16px;
    }
    .search-field {
      width: 100%;
      border: 1px solid var(--line);
      border-radius: 12px;
      padding: 10px 12px;
      background: var(--surface);
      color: var(--text);
      outline: none;
    }
    .search-field:focus { border-color: var(--brand); }
    .muted-note { color: var(--muted); margin: 0; }
    .toolbar {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 14px;
      margin-bottom: 16px;
    }
    .sort-select {
      border: 1px solid var(--line);
      border-radius: 12px;
      padding: 10px 12px;
      background: var(--surface);
      color: var(--text);
      outline: none;
    }
    .empty-state {
      grid-column: 1 / -1;
      text-align: center;
      padding: 60px 20px;
      color: var(--muted);
    }
    .empty-icon { font-size: 48px; margin-bottom: 12px; }
    .loading-state {
      text-align: center;
      padding: 80px 20px;
      color: var(--muted);
    }
    .loading-spinner { font-size: 48px; margin-bottom: 12px; }
    .list-footer {
      text-align: center;
      padding: 28px 0 8px;
      color: var(--muted);
    }
    .sentinel { height: 1px; }
    @media(max-width:980px) {
      .products-layout { grid-template-columns: 1fr; }
      .filter-panel { position: static; }
    }
  `],
})
export class ProductsComponent {
  private productService = inject(ProductService);
  private categoryService = inject(CategoryService);
  private cartService = inject(CartService);
  private toastService = inject(ToastService);
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private zone = inject(NgZone);

  readonly sortOptions = SORT_OPTIONS;
  readonly priceBucketOptions: { key: PriceBucketKey; label: string }[] = [
    { key: 'any', label: 'Any price' },
    { key: 'under1000', label: 'Under ₹1,000' },
    { key: '1000to10000', label: '₹1,000–₹10,000' },
    { key: 'above10000', label: '₹10,000 & above' },
  ];

  // The URL is the single source of filter state. queryParamMap as an observable, NOT
  // route.snapshot: navigating to /products?q=x while already on /products reuses this component
  // instance, so a snapshot read would never see the new value — that is exactly why the navbar
  // search used to do nothing. Deriving from the URL also makes the back button and shared links
  // work without any extra bookkeeping.
  // Seeded from the snapshot rather than requireSync: both behave identically while queryParamMap
  // emits synchronously on subscribe, but requireSync turns any future change to that into an
  // NG0601 that blanks the whole page. The snapshot is the same value with no failure mode.
  private params = toSignal(this.route.queryParamMap, {
    initialValue: this.route.snapshot.queryParamMap,
  });

  readonly search = computed(() => this.params().get('q') ?? '');
  readonly selectedCategoryIds = computed(() => this.params().getAll('categoryId'));
  readonly minPrice = computed(() => this.params().get('minPrice'));
  readonly maxPrice = computed(() => this.params().get('maxPrice'));
  readonly sortKey = computed<ProductSortKey>(() => {
    const raw = this.params().get('sort') as ProductSortKey | null;
    return raw && SORT_KEYS.includes(raw) ? raw : 'recommended';
  });

  readonly priceBucket = computed<PriceBucketKey>(() => {
    const min = this.minPrice();
    const max = this.maxPrice();
    const match = (Object.keys(PRICE_BUCKETS) as PriceBucketKey[]).find(
      (key) => PRICE_BUCKETS[key].min === min && PRICE_BUCKETS[key].max === max,
    );
    return match ?? 'any';
  });

  readonly hasActiveFilters = computed(
    () => !!this.search() || !!this.selectedCategoryIds().length || !!this.minPrice() || !!this.maxPrice(),
  );

  // Page is deliberately NOT part of this tuple: with infinite scroll a filter change always
  // restarts the accumulation from page 0. The custom equality stops an unrelated query-param
  // change (or a same-value re-navigation) from discarding an accumulated scroll for nothing.
  private filters = computed<ProductQuery>(
    () => ({
      search: this.search() || undefined,
      categoryIds: this.selectedCategoryIds(),
      minPrice: this.minPrice() ?? undefined,
      maxPrice: this.maxPrice() ?? undefined,
      sort: this.sortKey(),
    }),
    { equal: sameFilters },
  );

  readonly items = signal<Product[]>([]);
  readonly total = signal(0);
  readonly loading = signal(true);
  readonly loadingMore = signal(false);
  readonly error = signal<string | null>(null);
  readonly searchInput = signal('');
  private pageIndex = signal(0);

  readonly hasMore = computed(() => this.items().length < this.total());

  readonly categories = toSignal(
    this.categoryService.getCategories().pipe(catchError(() => of([] as Category[]))),
    { initialValue: [] as Category[] },
  );

  private sentinel = viewChild<ElementRef<HTMLElement>>('sentinel');
  private more$ = new Subject<void>();
  private retry$ = new Subject<void>();
  private typed$ = new Subject<string>();

  constructor() {
    const requests$ = merge(
      toObservable(this.filters).pipe(map((query): PageRequest => ({ query, page: 0, append: false }))),
      this.retry$.pipe(
        map((): PageRequest => ({
          query: this.filters(),
          page: this.pageIndex(),
          append: this.items().length > 0,
        })),
      ),
      // This guard is what keeps a fast scroll from requesting the same page repeatedly: the
      // sentinel can intersect several times before the first response lands.
      this.more$.pipe(
        filter(() => this.hasMore() && !this.loading() && !this.loadingMore()),
        map((): PageRequest => ({ query: this.filters(), page: this.pageIndex() + 1, append: true })),
      ),
    );

    requests$
      .pipe(
        tap((request) => {
          if (!request.append) {
            this.items.set([]);
            this.pageIndex.set(0);
            this.total.set(0);
          }
          (request.append ? this.loadingMore : this.loading).set(true);
          this.error.set(null);
        }),
        // switchMap over the MERGED stream, deliberately: a filter change mid-scroll cancels an
        // in-flight "load more", so a stale page can never append itself onto a list that has
        // already been reset. Running the two as separate subscriptions would need an explicit
        // generation token to get the same guarantee.
        switchMap((request) =>
          this.productService
            .getProducts({ ...request.query, page: request.page, size: PAGE_SIZE })
            .pipe(
              map((page) => ({ page, append: request.append })),
              catchError((httpError: HttpErrorResponse) => {
                this.error.set(this.messageFor(httpError));
                this.loading.set(false);
                this.loadingMore.set(false);
                // EMPTY rather than a blank page: a failed "load more" must leave everything
                // already on screen exactly where it is.
                return EMPTY;
              }),
            ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe(({ page, append }) => {
        this.items.update((previous) => (append ? [...previous, ...page.content] : page.content));
        this.pageIndex.set(page.number);
        this.total.set(page.totalElements);
        this.loading.set(false);
        this.loadingMore.set(false);
      });

    // Re-seed the box whenever the URL changes from elsewhere (navbar search, back button,
    // reload). Not a feedback loop: this effect never reads searchInput.
    effect(() => this.searchInput.set(this.search()));

    // Debounce on the input -> URL write, not on the URL -> fetch read. Debouncing the fetch would
    // still push a history entry per keystroke, and would also delay filter clicks that should
    // feel instant.
    this.typed$
      .pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe((value) => this.patchParams({ q: value || null }, true));

    // rootMargin starts the next page ~400px before the sentinel is actually visible, so the grid
    // usually extends before the user reaches the bottom.
    const observer = new IntersectionObserver(
      (entries) => {
        // zone.js does not patch IntersectionObserver, so this callback runs outside the Angular
        // zone and signal writes from it would not schedule change detection — the "Loading
        // more…" state would sit invisible until the XHR response happened to trigger a tick.
        // Re-entering the zone here is what makes the footer update immediately.
        if (entries.some((entry) => entry.isIntersecting)) {
          this.zone.run(() => this.more$.next());
        }
      },
      { rootMargin: '400px' },
    );
    // The sentinel is inside @if (hasMore()), so it is destroyed and recreated as the list grows
    // and as filters change. Observing in this effect keeps observe/unobserve paired with the
    // element's actual lifetime — ngAfterViewInit would latch onto a node that stops existing.
    effect((onCleanup) => {
      const element = this.sentinel()?.nativeElement;
      if (!element) return;
      observer.observe(element);
      onCleanup(() => observer.unobserve(element));
    });
    inject(DestroyRef).onDestroy(() => observer.disconnect());
  }

  isCategorySelected(categoryId: string): boolean {
    return this.selectedCategoryIds().includes(categoryId);
  }

  onSearchInput(value: string): void {
    this.searchInput.set(value);
    this.typed$.next(value);
  }

  onToggleCategory(categoryId: string, checked: boolean): void {
    const next = checked
      ? [...this.selectedCategoryIds(), categoryId]
      : this.selectedCategoryIds().filter((id) => id !== categoryId);
    this.patchParams({ categoryId: next.length ? next : null });
  }

  onPriceBucket(key: PriceBucketKey): void {
    this.patchParams({ minPrice: PRICE_BUCKETS[key].min, maxPrice: PRICE_BUCKETS[key].max });
  }

  onSort(key: ProductSortKey): void {
    // Omitted when it's the default, to keep shared URLs clean.
    this.patchParams({ sort: key === 'recommended' ? null : key });
  }

  onClearAll(): void {
    this.router.navigate(['/products']);
  }

  onLoadMore(): void {
    this.more$.next();
  }

  onRetry(): void {
    this.retry$.next();
  }

  onAddToCart(product: Product): void {
    this.cartService.addToCart(product.productId);
    this.toastService.success(`${product.title} added to cart`);
  }

  private patchParams(patch: Params, replaceUrl = false): void {
    this.router.navigate([], {
      relativeTo: this.route,
      queryParams: patch,
      queryParamsHandling: 'merge',
      // Typing shouldn't leave one history entry per keystroke; discrete filter clicks should be
      // back-button-worthy.
      replaceUrl,
    });
  }

  private messageFor(httpError: HttpErrorResponse): string {
    // The gateway rate-limits /api/v1/products/**, so 429 is a genuinely reachable response here
    // rather than a hypothetical.
    return httpError.status === 429
      ? 'Too many requests — please slow down and try again.'
      : 'Could not load products. Please try again.';
  }
}
