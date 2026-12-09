package com.ebee.brand.dto;

import lombok.Data;

import java.util.UUID;

@Data
public class BrandResponse {

    private UUID id;
    private String name;
    private boolean active;
    private long productCount;
}
