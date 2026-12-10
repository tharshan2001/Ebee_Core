package com.ebee.common;

import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.service.CustomerService;
import com.ebee.common.enums.District;
import com.ebee.importer.service.ImportResult;
import com.ebee.importer.service.ImportService;
import com.ebee.importer.service.ImportType;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Batched inserts are grouped by table, so a row can be written before the one it points to by id.
 * Each flow here inserts child, parent, child in one transaction.
 */
@Transactional
class BatchedInsertOrderTest extends RealDatabaseTest {

    @Autowired private ImportService imports;
    @Autowired private OrderService orders;
    @Autowired private CustomerService customerService;
    @Autowired private com.ebee.inventory.service.InventoryService inventory;
    @Autowired private EntityManager entityManager;

    private void importAll(ImportType type, String csv) throws IOException {
        ImportResult r = imports.run(type, new MockMultipartFile("file", "f.csv", "text/csv", csv.getBytes()), false);
        assertThat(r.errors()).as("%s", type).isEmpty();
        entityManager.flush();
    }

    @Test
    void customerImportWithOpeningBalances() throws IOException {
        StringBuilder csv = new StringBuilder("phone,first_name,last_name,district,opening_balance\n");
        for (int i = 0; i < 3; i++) {
            csv.append(nextPhone()).append(",C").append(i).append(i == 1 ? ",X,JF,-100\n" : ",X,JF,100\n");
        }
        importAll(ImportType.CUSTOMERS, csv.toString());
    }

    @Test
    void supplierImportWithOpeningBalances() throws IOException {
        StringBuilder csv = new StringBuilder("name,address_line1,city,opening_balance\n");
        for (int i = 0; i < 3; i++) {
            csv.append("Sup ").append(i).append(' ').append(suffix).append(",1 Road,Jaffna,100\n");
        }
        importAll(ImportType.SUPPLIERS, csv.toString());
    }

    private Customer districtCustomer() {
        Customer customer = Customer.builder().firstName("A").lastName("B").phoneNumber(nextPhone())
                .customerCode("CU-" + java.util.UUID.randomUUID().toString().substring(0, 8))
                .build();
        Address address = Address.builder().street("1").city("Jaffna").country("Sri Lanka").district(District.JF).build();
        address.setCustomer(customer);
        customer.setAddress(address);
        return customerRepository.save(customer);
    }

    private void order(Customer customer, Product product, PaymentMethod method, String paid) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(product.getItemCode());
        item.setQuantity(BigDecimal.ONE);
        OrderRequest request = new OrderRequest();
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(method);
        request.setPaidAmount(paid == null ? null : new BigDecimal(paid));
        request.setItems(List.of(item));
        orders.createOrder(request);
        entityManager.flush();
    }

    private Product stocked() {
        Product product = product("100");
        var request = new com.ebee.stock.dto.StockRequest();
        request.setProductId(product.getId());
        request.setQuantityChange(BigDecimal.TEN);
        request.setUnitCost(BigDecimal.ONE);
        request.setMovementType(com.ebee.stock.enums.StockMovementType.IN);
        inventory.adjustStock(request);
        entityManager.flush();
        return product;
    }

    @Test
    void orderPaidUpFront() {
        order(districtCustomer(), stocked(), PaymentMethod.CASH, "100");
    }

    @Test
    void oneAccountPaymentSettlingSeveralOrders() {
        Customer customer = districtCustomer();
        Product product = stocked();
        order(customer, product, PaymentMethod.CREDIT, null);
        order(customer, product, PaymentMethod.CREDIT, null);
        entityManager.clear();
        customerService.recordCustomerPayment(customer.getId(),
                new RecordPaymentRequest(new BigDecimal("200"), PaymentMethod.CASH, null, null, null));
        entityManager.flush();
    }
}
