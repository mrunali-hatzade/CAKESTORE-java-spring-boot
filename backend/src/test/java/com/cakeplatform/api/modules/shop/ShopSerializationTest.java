package com.cakeplatform.api.modules.shop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopSerializationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("DEF-04: Shop serializes isDeleted property instead of deleted")
    void shopSerializesIsDeletedPropertyConsistently() throws Exception {
        Shop deletedShop = new Shop();
        deletedShop.setId(101L);
        deletedShop.setBusinessName("Deleted Bakery");
        deletedShop.setDeleted(true);

        JsonNode deletedJson = objectMapper.readTree(objectMapper.writeValueAsString(deletedShop));
        assertTrue(deletedJson.has("isDeleted"), "Serialized Shop must expose isDeleted");
        assertTrue(deletedJson.get("isDeleted").asBoolean(), "isDeleted must be true when shop is soft-deleted");
        assertFalse(deletedJson.has("deleted"), "Shop must not serialize duplicate/legacy deleted field");

        Shop activeShop = new Shop();
        activeShop.setId(102L);
        activeShop.setBusinessName("Active Bakery");
        activeShop.setDeleted(false);

        JsonNode activeJson = objectMapper.readTree(objectMapper.writeValueAsString(activeShop));
        assertTrue(activeJson.has("isDeleted"));
        assertFalse(activeJson.get("isDeleted").asBoolean());
        assertFalse(activeJson.has("deleted"));
    }
}
