package com.ebee.product.mapper;

import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.entity.Product;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface ProductMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "isActive", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "inventories", ignore = true)
    @Mapping(target = "unitId", ignore = true)
    @Mapping(target = "parentProductId", ignore = true)
    @Mapping(target = "variationName", ignore = true)
    @Mapping(target = "productType", ignore = true)
    @Mapping(target = "notForSelling", ignore = true)
    Product toEntity(ProductRequest request);

    @Mapping(target = "inventory", ignore = true)
    ProductResponse toResponse(Product product);

    List<ProductResponse> toResponseList(List<Product> products);
}
