package com.ebee.combo.service;

import com.ebee.combo.entity.Combo;
import com.ebee.combo.mapper.ComboMapper;
import com.ebee.combo.repository.ComboRepository;
import com.ebee.common.security.SecurityService;
import com.ebee.inventory.service.InventoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ComboVisibilityTest {

    @Mock private ComboRepository comboRepository;
    @Mock private InventoryService inventoryService;
    @Mock private ComboMapper comboMapper;
    @Mock private SecurityService securityService;
    @InjectMocks private ComboServiceImpl comboService;

    @Test
    void thePublicCannotReadAWithdrawnCombo() {
        UUID id = UUID.randomUUID();
        Combo combo = Combo.builder().id(id).isActive(false).items(new ArrayList<>()).build();
        when(comboRepository.findByIdWithDetails(id)).thenReturn(Optional.of(combo));

        assertThat(comboService.getComboById(id).isSuccess()).isFalse();
    }
}
