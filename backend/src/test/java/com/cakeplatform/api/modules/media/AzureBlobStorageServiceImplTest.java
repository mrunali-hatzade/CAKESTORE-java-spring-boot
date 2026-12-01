package com.cakeplatform.api.modules.media;

import com.azure.storage.blob.models.BlobHttpHeaders;
import com.azure.storage.blob.models.UserDelegationKey;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.security.ShopContextHolder;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import com.cakeplatform.api.security.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.InputStream;
import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class AzureBlobStorageServiceImplTest {

    @Mock
    private ShopAccessValidator shopAccessValidator;

    private AzureBlobStorageServiceImpl service;
    private UserDelegationKey nextDelegationKey;
    private boolean lastUploadPrivate;
    private String lastUploadPath;
    private long lastUploadSize;
    private Boolean lastDeletePrivate;
    private String lastDeletePath;
    private String nextUploadUrl;
    private String nextSasUrl;
    private BlobServiceSasSignatureValues lastSasValues;
    private UserDelegationKey lastSasKey;

    @BeforeEach
    void setUp() {
        service = new AzureBlobStorageServiceImpl(
                "dummyaccount",
                "cakestore-public",
                "cakestore-private",
                "",
                shopAccessValidator
        ) {
            @Override
            protected String uploadToContainer(boolean isPrivate, String blobPath, InputStream data, long size, BlobHttpHeaders headers) {
                lastUploadPrivate = isPrivate;
                lastUploadPath = blobPath;
                lastUploadSize = size;
                return nextUploadUrl;
            }

            @Override
            protected void deleteFromContainer(boolean isPrivate, String blobPath) {
                lastDeletePrivate = isPrivate;
                lastDeletePath = blobPath;
            }

            @Override
            protected String generatePrivateBlobSasUrl(String blobPath, BlobServiceSasSignatureValues sasValues, UserDelegationKey userDelegationKey) {
                lastSasValues = sasValues;
                lastSasKey = userDelegationKey;
                return nextSasUrl;
            }

            @Override
            protected UserDelegationKey fetchUserDelegationKey(OffsetDateTime keyStart, OffsetDateTime keyExpiry) {
                return nextDelegationKey;
            }
        };
        ReflectionTestUtils.setField(service, "publicContainerName", "cakestore-public");
        ReflectionTestUtils.setField(service, "privateContainerName", "cakestore-private");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        ShopContextHolder.clear();
    }

    private void mockAuthenticatedUser(Long userId, Long shopId) {
        User user = new User();
        user.setId(userId);
        user.setEmail("owner@test.com");
        user.setRole(UserRole.SHOP_OWNER);
        user.setStatus(UserStatus.ACTIVE);
        CustomUserDetails details = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities())
        );

        Shop shop = new Shop();
        shop.setId(shopId);
        shop.setOwner(user);
        when(shopAccessValidator.getShopByOwnerId(userId)).thenReturn(shop);
    }

    @Test
    void storeFile_Authenticated_PublicMedia() throws Exception {
        mockAuthenticatedUser(1L, 17L);

        MockMultipartFile file = new MockMultipartFile("file", "image.jpg", "image/jpeg", "content".getBytes());
        nextUploadUrl = "https://dummyaccount.blob.core.windows.net/cakestore-public/shops/17/products/uuid.jpg";

        String url = service.storeFile(file, "products");

        assertTrue(url.contains("/cakestore-public/shops/17/products/"));
        assertFalse(lastUploadPrivate);
        assertTrue(lastUploadPath.startsWith("shops/17/products/"));
        assertTrue(lastUploadPath.endsWith(".jpg"));
        assertEquals(file.getSize(), lastUploadSize);
    }

    @Test
    void storeFile_Authenticated_PrivateMedia() throws Exception {
        mockAuthenticatedUser(2L, 5L);

        MockMultipartFile file = new MockMultipartFile("file", "doc.pdf", "application/pdf", "content".getBytes());
        nextUploadUrl = "https://dummyaccount.blob.core.windows.net/cakestore-private/shops/5/verifications/uuid.pdf";

        String url = service.storeFile(file, "verifications");

        assertTrue(url.contains("/cakestore-private/shops/5/verifications/"));
        assertTrue(lastUploadPrivate);
        assertTrue(lastUploadPath.startsWith("shops/5/verifications/"));
        assertTrue(lastUploadPath.endsWith(".pdf"));
    }

    @Test
    void storeFile_Unassigned_WhenNoShopOrUser() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "ref.jpg", "image/jpeg", "content".getBytes());
        nextUploadUrl = "https://dummy.blob.core/public/unassigned/custom-cake-references/uuid.jpg";

        service.storeFile(file, "custom-cake-references");

        assertFalse(lastUploadPrivate);
        assertTrue(lastUploadPath.startsWith("unassigned/custom-cake-references/"));
    }

    @Test
    void storeFile_WithShopContextHolder_RegistrationFlow() throws Exception {
        ShopContextHolder.setShopId(99L);
        try {
            MockMultipartFile file = new MockMultipartFile("file", "fssai.pdf", "application/pdf", "content".getBytes());
            nextUploadUrl = "https://dummy.blob.core/private/shops/99/verifications/uuid.pdf";

            service.storeFile(file, "verifications");

            assertTrue(lastUploadPrivate);
            assertTrue(lastUploadPath.startsWith("shops/99/verifications/"));
        } finally {
            ShopContextHolder.clear();
        }
    }

    @Test
    void deleteFileByUrl_PublicBlob() {
        String url = "https://dummyaccount.blob.core.windows.net/cakestore-public/shops/17/products/image.jpg";

        boolean result = service.deleteFileByUrl(url);

        assertTrue(result);
        assertEquals(Boolean.FALSE, lastDeletePrivate);
        assertEquals("shops/17/products/image.jpg", lastDeletePath);
    }

    @Test
    void deleteFileByUrl_PrivateBlob() {
        String url = "https://dummyaccount.blob.core.windows.net/cakestore-private/shops/17/verifications/doc.pdf";

        boolean result = service.deleteFileByUrl(url);

        assertTrue(result);
        assertEquals(Boolean.TRUE, lastDeletePrivate);
        assertEquals("shops/17/verifications/doc.pdf", lastDeletePath);
    }

    @Test
    void generateSignedUrl_PublicBlob_ReturnsOriginal() {
        String url = "https://dummyaccount.blob.core.windows.net/cakestore-public/shops/17/products/image.jpg";
        String signed = service.generateSignedUrl(url);
        assertEquals(url, signed);
    }

    @Test
    void generateSignedUrl_PrivateBlob() {
        String url = "https://dummyaccount.blob.core.windows.net/cakestore-private/shops/17/verifications/doc.pdf";
        nextDelegationKey = new UserDelegationKey();
        nextSasUrl = url + "?sig=dummy_signature";

        String signed = service.generateSignedUrl(url);

        assertEquals(url + "?sig=dummy_signature", signed);
        assertSame(nextDelegationKey, lastSasKey);
        assertNotNull(lastSasValues.getExpiryTime());
    }
}
