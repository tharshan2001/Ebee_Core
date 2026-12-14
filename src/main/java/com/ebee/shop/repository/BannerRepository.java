package com.ebee.shop.repository;

import com.ebee.shop.entity.Banner;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface BannerRepository extends JpaRepository<Banner, UUID> {

    List<Banner> findAllByOrderBySortOrderAscTitleAsc();

    @Query("SELECT b FROM Banner b WHERE b.active = true AND (b.startsAt IS NULL OR b.startsAt <= :now) "
            + "AND (b.endsAt IS NULL OR b.endsAt > :now) ORDER BY b.sortOrder, b.title")
    List<Banner> findShowing(@Param("now") LocalDateTime now);
}
