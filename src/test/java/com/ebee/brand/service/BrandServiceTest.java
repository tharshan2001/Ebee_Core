package com.ebee.brand.service;

import com.ebee.brand.dto.BrandRequest;
import com.ebee.brand.dto.BrandResponse;
import com.ebee.brand.entity.Brand;
import com.ebee.brand.repository.BrandRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BrandServiceTest {

    @Mock private BrandRepository brandRepository;
    @InjectMocks private BrandService brandService;

    private BrandRequest request(String name) {
        BrandRequest r = new BrandRequest();
        r.setName(name);
        return r;
    }

    private Brand brand(String name, boolean active) {
        return Brand.builder().id(UUID.randomUUID()).name(name).isActive(active).build();
    }

    @Test
    void createsANewBrandWithTheTrimmedName() {
        when(brandRepository.findByNameIgnoreCase("Samsung")).thenReturn(Optional.empty());
        when(brandRepository.saveAndFlush(any(Brand.class))).thenAnswer(i -> i.getArgument(0));

        BrandResponse created = brandService.createBrand(request("  Samsung "));

        assertThat(created.getName()).isEqualTo("Samsung");
        assertThat(created.isActive()).isTrue();
    }

    @Test
    void refusesADuplicateActiveBrandIgnoringCase() {
        when(brandRepository.findByNameIgnoreCase("samsung")).thenReturn(Optional.of(brand("Samsung", true)));

        assertThatThrownBy(() -> brandService.createBrand(request("samsung")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void creatingADeletedBrandBringsItBack() {
        Brand deleted = brand("Samsung", false);
        when(brandRepository.findByNameIgnoreCase("Samsung")).thenReturn(Optional.of(deleted));
        when(brandRepository.saveAndFlush(deleted)).thenReturn(deleted);

        BrandResponse response = brandService.createBrand(request("Samsung"));

        assertThat(response.isActive()).isTrue();
    }

    @Test
    void renamingMovesProductsToTheNewName() {
        Brand existing = brand("Samsng", true);
        when(brandRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(brandRepository.existsByNameIgnoreCaseAndIdNot("Samsung", existing.getId())).thenReturn(false);
        when(brandRepository.saveAndFlush(existing)).thenReturn(existing);

        brandService.updateBrand(existing.getId(), request("Samsung"));

        verify(brandRepository).renameOnProducts("Samsng", "Samsung");
    }

    @Test
    void renamingToAnotherBrandsNameIsRefused() {
        Brand existing = brand("LG", true);
        when(brandRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(brandRepository.existsByNameIgnoreCaseAndIdNot("Samsung", existing.getId())).thenReturn(true);

        assertThatThrownBy(() -> brandService.updateBrand(existing.getId(), request("Samsung")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(brandRepository, never()).renameOnProducts(anyString(), anyString());
    }

    @Test
    void changingOnlyTheCaseStillRenamesProducts() {
        Brand existing = brand("samsung", true);
        when(brandRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(brandRepository.saveAndFlush(existing)).thenReturn(existing);

        brandService.updateBrand(existing.getId(), request("Samsung"));

        verify(brandRepository).renameOnProducts("samsung", "Samsung");
    }

    @Test
    void deleteHidesTheBrandRatherThanRemovingIt() {
        Brand existing = brand("LG", true);
        when(brandRepository.findById(existing.getId())).thenReturn(Optional.of(existing));

        brandService.deleteBrand(existing.getId());

        assertThat(existing.getIsActive()).isFalse();
        verify(brandRepository).save(existing);
    }

    @Test
    void deletingTwiceIsRefused() {
        Brand gone = brand("LG", false);
        when(brandRepository.findById(gone.getId())).thenReturn(Optional.of(gone));

        assertThatThrownBy(() -> brandService.deleteBrand(gone.getId()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownIdIsNotFound() {
        UUID id = UUID.randomUUID();
        when(brandRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> brandService.getBrandById(id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listShowsProductCountsCaseInsensitively() {
        when(brandRepository.findByIsActiveTrueOrderByName()).thenReturn(List.of(brand("Samsung", true), brand("LG", true)));
        when(brandRepository.countActiveProductsByBrand()).thenReturn(List.<Object[]>of(new Object[]{"samsung", 3L}));

        List<BrandResponse> all = brandService.getAllBrands();

        assertThat(all).extracting(BrandResponse::getName).containsExactly("Samsung", "LG");
        assertThat(all).extracting(BrandResponse::getProductCount).containsExactly(3L, 0L);
    }

    @Test
    void resolveReturnsNullForBlank() {
        assertThat(brandService.resolve(null)).isNull();
        assertThat(brandService.resolve("   ")).isNull();
    }

    @Test
    void resolveReturnsTheRegisteredSpelling() {
        when(brandRepository.findByNameIgnoreCase("samsung")).thenReturn(Optional.of(brand("Samsung", true)));

        assertThat(brandService.resolve(" samsung ")).isEqualTo("Samsung");
        verify(brandRepository, never()).save(any());
    }

    @Test
    void resolveRegistersAnUnknownBrand() {
        when(brandRepository.findByNameIgnoreCase("Kandy Gold")).thenReturn(Optional.empty());
        when(brandRepository.save(any(Brand.class))).thenAnswer(i -> i.getArgument(0));

        assertThat(brandService.resolve("Kandy Gold")).isEqualTo("Kandy Gold");
        verify(brandRepository).save(any(Brand.class));
    }

    @Test
    void resolveBringsBackADeletedBrand() {
        Brand deleted = brand("LG", false);
        when(brandRepository.findByNameIgnoreCase("LG")).thenReturn(Optional.of(deleted));
        when(brandRepository.save(deleted)).thenReturn(deleted);

        assertThat(brandService.resolve("LG")).isEqualTo("LG");
        assertThat(deleted.getIsActive()).isTrue();
    }

    @Test
    void resolveRefusesAnOverlongName() {
        assertThatThrownBy(() -> brandService.resolve("x".repeat(101))).isInstanceOf(IllegalArgumentException.class);
    }
}
