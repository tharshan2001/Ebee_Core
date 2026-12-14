package com.ebee.shop.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.util.PaginationUtils;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.order.repository.OrderRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.shop.entity.ProductReview;
import com.ebee.shop.repository.ProductReviewRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class ReviewService {

    private final ProductReviewRepository reviews;
    private final ProductRepository products;
    private final CustomerRepository customers;
    private final OrderRepository orders;

    public ReviewService(ProductReviewRepository reviews, ProductRepository products,
                         CustomerRepository customers, OrderRepository orders) {
        this.reviews = reviews;
        this.products = products;
        this.customers = customers;
        this.orders = orders;
    }

    @Transactional(readOnly = true)
    public ShopExtras.Reviews list(UUID productId) {
        Object[] summary = reviews.summary(productId).get(0);
        Double average = summary[0] == null ? null : Math.round(((Number) summary[0]).doubleValue() * 10) / 10.0;
        return new ShopExtras.Reviews(average, ((Number) summary[1]).longValue(),
                reviews.findTop50ByProductIdAndHiddenFalseOrderByCreatedAtDesc(productId).stream()
                        .map(r -> new ShopExtras.Review(r.getCustomer().getFirstName(), r.getRating(), r.getComment(),
                                r.getCreatedAt()))
                        .toList());
    }

    /** Only someone who received the product may rate it. */
    @Transactional
    public void write(String phone, UUID productId, ShopExtras.ReviewRequest request) {
        Product product = products.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product", "id", productId));
        Customer customer = customers.findByPhoneNumber(phone)
                .filter(c -> orders.customerReceived(c.getId(), productId))
                .orElseThrow(() -> new IllegalStateException("You can rate this after it has been delivered to you"));
        ProductReview review = reviews.findByProductIdAndCustomerId(productId, customer.getId())
                .orElseGet(() -> new ProductReview(product, customer));
        String comment = request.comment() == null || request.comment().isBlank() ? null : request.comment().trim();
        review.write(request.rating(), comment);
        reviews.save(review);
    }

    @Transactional(readOnly = true)
    public Page<ShopExtras.AdminReview> all(int page, int size) {
        return reviews.findAllByOrderByCreatedAtDesc(
                        PageRequest.of(PaginationUtils.safePage(page), PaginationUtils.safeSize(size)))
                .map(r -> new ShopExtras.AdminReview(r.getId(), r.getProduct().getName(), r.getProduct().getItemCode(),
                        (r.getCustomer().getFirstName() + " " + r.getCustomer().getLastName()).trim(),
                        r.getCustomer().getPhoneNumber(), r.getRating(), r.getComment(), r.isHidden(), r.getCreatedAt()));
    }

    @Transactional
    public void setHidden(UUID id, boolean hidden) {
        ProductReview review = reviews.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Review", "id", id));
        review.setHidden(hidden);
    }
}
