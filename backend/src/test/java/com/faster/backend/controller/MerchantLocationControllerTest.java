package com.faster.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;

import com.faster.backend.entity.User;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.MerchantLocationService;

@ExtendWith(MockitoExtension.class)
class MerchantLocationControllerTest {

    @Mock
    private MerchantLocationService locationService;

    @Mock
    private AuthenticatedUserResolver authResolver;

    @Mock
    private Authentication auth;

    private MerchantLocationController controller;

    @BeforeEach
    void setUp() {
        controller = new MerchantLocationController(locationService, authResolver);
        when(authResolver.resolveId(auth)).thenReturn(5L);
    }

    // Every new store starts without a pin. This used to be a 500, and the
    // Hours page then showed made-up hours over the real ones.
    @Test
    void aStoreWithoutAPinGetsEmptyValuesInsteadOfAnError() {
        when(locationService.getLocation(5L)).thenReturn(new User());

        ResponseEntity<?> response = controller.getLocation(auth);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        Map<?, ?> body = (Map<?, ?>) response.getBody();
        assertThat(body.containsKey("storeLatitude")).isTrue();
        assertThat(body.get("storeLatitude")).isNull();
        assertThat(body.get("storeLongitude")).isNull();
        assertThat(body.get("storeAddress")).isEqualTo("");
    }

    @Test
    void aStoreWithAPinGetsItsPlace() {
        User store = new User();
        store.setStoreLatitude(34.255);
        store.setStoreLongitude(35.658);
        store.setStoreAddress("Main street");
        when(locationService.getLocation(5L)).thenReturn(store);

        assertThat(controller.getLocation(auth).getBody()).isEqualTo(Map.of(
                "storeLatitude", 34.255,
                "storeLongitude", 35.658,
                "storeAddress", "Main street"));
    }
}
