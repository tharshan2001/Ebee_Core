package com.ebee.shop.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.port.StoragePort;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.entity.Banner;
import com.ebee.shop.repository.BannerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class BannerService {

    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_BYTES = 2 * 1024 * 1024;

    private final BannerRepository banners;
    private final StoragePort storage;

    public BannerService(BannerRepository banners, StoragePort storage) {
        this.banners = banners;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.BannerResponse> showing() {
        return banners.findShowing(LocalDateTime.now()).stream().map(BannerService::response).toList();
    }

    @Transactional(readOnly = true)
    public List<ShopExtras.BannerResponse> all() {
        return banners.findAllByOrderBySortOrderAscTitleAsc().stream().map(BannerService::response).toList();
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
        String link = r.link() == null || r.link().isBlank() ? null : r.link().trim();
        // Only places inside the shop, so a banner can never send a customer elsewhere.
        if (link != null && (!link.startsWith("/") || link.startsWith("//") || link.contains("\\"))) {
            throw new IllegalArgumentException("A link is a page of the shop, like /?category=Furniture");
        }
        if (r.startsAt() != null && r.endsAt() != null && !r.endsAt().isAfter(r.startsAt())) {
            throw new IllegalArgumentException("The end must be after the start");
        }
        banner.set(r.title().trim(), link, r.sortOrder(), r.active() == null || r.active(), r.startsAt(), r.endsAt());
        return response(banners.save(banner));
    }

    private static ShopExtras.BannerResponse response(Banner b) {
        return new ShopExtras.BannerResponse(b.getId(), b.getTitle(), b.getImageUrl(), b.getLink(), b.getSortOrder(),
                b.isActive(), b.getStartsAt(), b.getEndsAt());
    }
}
