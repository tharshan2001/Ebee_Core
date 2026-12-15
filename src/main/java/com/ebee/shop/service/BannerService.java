package com.ebee.shop.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.port.StoragePort;
import com.ebee.product.repository.ProductRepository;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.entity.Banner;
import com.ebee.shop.repository.BannerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class BannerService {

    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_BYTES = 2 * 1024 * 1024;
    private static final String PICKED = "/?banner=";

    private final BannerRepository banners;
    private final StoragePort storage;
    private final ProductRepository products;

    public BannerService(BannerRepository banners, StoragePort storage, ProductRepository products) {
        this.banners = banners;
        this.storage = storage;
        this.products = products;
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.BannerResponse> showing() {
        return banners.findShowing(LocalDateTime.now()).stream().map(b -> response(b, List.of())).toList();
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.BannerResponse> all() {
        return banners.findAllByOrderBySortOrderAscTitleAsc().stream().map(this::response).toList();
    }

    @Transactional
    public ShopExtras.BannerResponse create(ShopExtras.BannerRequest request) {
        return save(new Banner(), request);
    }

    @Transactional
    public ShopExtras.BannerResponse update(UUID id, ShopExtras.BannerRequest request) {
        return save(find(id), request);
    }

    /** Phones load this on every visit, so large pictures are refused. */
    @Transactional
    public ShopExtras.BannerResponse setImage(UUID id, MultipartFile image) {
        if (image == null || image.isEmpty() || !IMAGE_TYPES.contains(image.getContentType())) {
            throw new IllegalArgumentException("Choose a JPEG, PNG or WebP picture");
        }
        if (image.getSize() > MAX_BYTES) {
            throw new IllegalArgumentException("The picture must be under 2 MB");
        }
        Banner banner = find(id);
        banner.setImageUrl(storage.uploadFile(image, "banners/" + id, "banner"));
        return response(banners.save(banner));
    }

    @Transactional
    public void delete(UUID id) {
        banners.delete(find(id));
    }

    private Banner find(UUID id) {
        return banners.findById(id).orElseThrow(() -> new ResourceNotFoundException("Banner", "id", id));
    }

    private ShopExtras.BannerResponse save(Banner banner, ShopExtras.BannerRequest r) {
        Set<UUID> chosen = r.productIds() == null ? Set.of() : new HashSet<>(r.productIds());
        String link = r.link() == null || r.link().isBlank() ? null : r.link().trim();
        if (chosen.isEmpty() && link != null && link.startsWith(PICKED)) {
            throw new IllegalArgumentException("Choose at least one product");
        }
        if (products.findAllById(chosen).size() != chosen.size()) {
            throw new IllegalArgumentException("One of those products no longer exists");
        }
        // Only places inside the shop, so a banner can never send a customer elsewhere.
        if (link != null && (!link.startsWith("/") || link.startsWith("//") || link.contains("\\"))) {
            throw new IllegalArgumentException("A link is a page of the shop, like /?category=Furniture");
        }
        if (r.startsAt() != null && r.endsAt() != null && !r.endsAt().isAfter(r.startsAt())) {
            throw new IllegalArgumentException("The end must be after the start");
        }
        banner.set(r.title().trim(), link, r.sortOrder(), r.active() == null || r.active(), r.startsAt(), r.endsAt());
        banner.choose(chosen);
        Banner saved = banners.save(banner);
        // Hand-picked products are reached through the banner itself, which has an id only once saved.
        if (!chosen.isEmpty()) {
            saved.setLink(PICKED + saved.getId());
        }
        return response(saved);
    }

    private ShopExtras.BannerResponse response(Banner b) {
        return response(b, products.findAllById(b.getProductIds()).stream()
                .map(p -> new ShopExtras.BannerProduct(p.getId(), p.getName(), p.getItemCode()))
                .sorted(Comparator.comparing(ShopExtras.BannerProduct::name, String.CASE_INSENSITIVE_ORDER))
                .toList());
    }

    private static ShopExtras.BannerResponse response(Banner b, List<ShopExtras.BannerProduct> picked) {
        return new ShopExtras.BannerResponse(b.getId(), b.getTitle(), b.getImageUrl(), b.getLink(), b.getSortOrder(),
                b.isActive(), b.getStartsAt(), b.getEndsAt(), picked);
    }
}
