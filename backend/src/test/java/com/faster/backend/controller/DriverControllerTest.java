package com.faster.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import com.faster.backend.entity.User;
import com.faster.backend.entity.User.DriverVerificationStatus;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.UserRepository;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.DriverService;
import com.faster.backend.service.FileStorageService;
import com.faster.backend.service.LocationService;

@ExtendWith(MockitoExtension.class)
class DriverControllerTest {

    @Mock
    private DriverService driverService;
    @Mock
    private LocationService locationService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuthenticatedUserResolver authResolver;
    @Mock
    private FileStorageService fileStorageService;
    @InjectMocks
    private DriverController controller;

    private final User driver = User.builder().id(3L).role(User.Role.DRIVER)
            .vehicleType("CAR").vehiclePlate("B 123")
            .driverPhotoUrl("old.jpg").nationalIdUrl("id.jpg").build();

    @BeforeEach
    void setUp() {
        lenient().when(authResolver.resolveId(any())).thenReturn(3L);
        lenient().when(userRepository.findById(3L)).thenReturn(Optional.of(driver));
        lenient().when(fileStorageService.savePrivateImage(any(), any(), any())).thenReturn("new.jpg");
    }

    private void sendForm() {
        DriverController.DriverProfileRequest form = new DriverController.DriverProfileRequest();
        form.setVehicleType("MOTO");
        controller.submitProfile(form, null);
    }

    private void sendPhoto(String type) {
        controller.uploadDocument(type,
                new MockMultipartFile("file", new byte[] { 1 }), null);
    }

    // Copies of an identity card stayed on the server for ever.
    @Test
    void aReplacedDocumentIsDeletedAfterTheNewOneIsSaved() {
        sendPhoto("NATIONAL_ID");
        var order = org.mockito.Mockito.inOrder(userRepository, fileStorageService);
        order.verify(userRepository).save(driver);
        order.verify(fileStorageService).deletePrivateImage("id.jpg");
    }

    // The app showed the form again after a failed call, and sending it put
    // a working driver back in the queue.
    @Test
    void anApprovedDriverStaysApproved() {
        driver.setVerificationStatus(DriverVerificationStatus.APPROVED);
        assertThatThrownBy(this::sendForm).isInstanceOf(BusinessException.class)
                .hasMessageContaining("already approved");
        assertThat(driver.getVehicleType()).isEqualTo("CAR");
        verify(userRepository, never()).save(any());
    }

    @Test
    void aRefusedDriverMaySendTheFormAgain() {
        driver.setVerificationStatus(DriverVerificationStatus.REJECTED);
        sendForm();
        assertThat(driver.getVerificationStatus()).isEqualTo(DriverVerificationStatus.SUBMITTED);
    }

    // What the admin approved was the old photo.
    @Test
    void aNewDocumentOfAnApprovedDriverIsCheckedAgain() {
        driver.setVerificationStatus(DriverVerificationStatus.APPROVED);
        sendPhoto("NATIONAL_ID");
        assertThat(driver.getNationalIdUrl()).isEqualTo("new.jpg");
        assertThat(driver.getVerificationStatus()).isEqualTo(DriverVerificationStatus.SUBMITTED);
    }

    @Test
    void aFirstDocumentDoesNotSendTheForm() {
        driver.setVerificationStatus(DriverVerificationStatus.PENDING);
        sendPhoto("PROFILE_PHOTO");
        assertThat(driver.getVerificationStatus()).isEqualTo(DriverVerificationStatus.PENDING);
    }
}
