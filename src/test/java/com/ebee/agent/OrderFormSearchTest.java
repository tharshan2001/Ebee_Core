package com.ebee.agent;

import com.ebee.agent.entity.Agent;
import com.ebee.agent.service.AgentService;
import com.ebee.product.entity.Product;
import com.ebee.product.service.ProductService;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** The agent and product pickers on the order form. */
@Transactional
class OrderFormSearchTest extends RealDatabaseTest {

    @Autowired private AgentService agents;
    @Autowired private ProductService products;

    @Test
    void agentsAreFoundByCodeAndFullName() {
        Agent agent = agent();

        assertThat(agents.searchAgents(agent.getAgentCode().toLowerCase())).extracting(a -> a.getId()).containsExactly(agent.getId());
        assertThat(agents.searchAgents("test agent")).extracting(a -> a.getId()).contains(agent.getId());
    }

    @Test
    void productsAreFoundHoweverTheyAreCapitalised() {
        Product product = product("100");

        assertThat(products.searchProducts("TEST PRODUCT " + suffix)).extracting(p -> p.getId()).containsExactly(product.getId());
    }
}
