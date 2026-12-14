package com.ebee.shop.repository;

import com.ebee.shop.entity.SavedAddress;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SavedAddressRepository extends JpaRepository<SavedAddress, UUID> {

    List<SavedAddress> findByPhoneOrderByCreatedAt(String phone);

    long countByPhone(String phone);

    void deleteByPhoneAndId(String phone, UUID id);
}
