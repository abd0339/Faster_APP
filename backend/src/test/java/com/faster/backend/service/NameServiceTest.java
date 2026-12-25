package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.exception.NotFoundException;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class NameServiceTest {

    @Mock private UserRepository userRepository;
    @InjectMocks private NameService service;

    private User user(User.Role role, User.DriverVerificationStatus status) {
        User u = User.builder().id(9L).fullName("Test Merchant").role(role).build();
        u.setVerificationStatus(status);
        when(userRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void aStoreCanRenameItself() {
        User u = user(User.Role.MERCHANT, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "  Faster   Demo Bakery ");
        assertEquals("Faster Demo Bakery", u.getFullName());
        verify(userRepository).save(u);
    }

    @Test
    void aCustomerCanUseAnArabicName() {
        User u = user(User.Role.CUSTOMER, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "رنا حداد");
        assertEquals("رنا حداد", u.getFullName());
    }

    @Test
    void aDriverWhoseIdWasSentCannotRenameThemselves() {
        for (User.DriverVerificationStatus s : new User.DriverVerificationStatus[] {
                User.DriverVerificationStatus.SUBMITTED, User.DriverVerificationStatus.APPROVED }) {
            User u = user(User.Role.DRIVER, s);
            BusinessException e = assertThrows(BusinessException.class,
                    () -> service.changeOwnName(9L, "Someone Else"));
            assertTrue(e.getMessage().contains("ID documents"));
            assertEquals("Test Merchant", u.getFullName());
        }
        verify(userRepository, never()).save(any());
    }

    @Test
    void aNewDriverCanStillFixTheirName() {
        User u = user(User.Role.DRIVER, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "Karim Nassar");
        assertEquals("Karim Nassar", u.getFullName());
    }

    @Test
    void theAdminCanRenameAnApprovedDriver() {
        User u = user(User.Role.DRIVER, User.DriverVerificationStatus.APPROVED);
        service.changeNameByAdmin(9L, "Karim Nassar");
        assertEquals("Karim Nassar", u.getFullName());
    }

    @Test
    void badNamesAreRefusedAndNothingIsSaved() {
        user(User.Role.CUSTOMER, User.DriverVerificationStatus.PENDING);
        for (String bad : new String[] { "  ", "ab", "x".repeat(51), "Rana\u0000", "Ra\u0007na" }) {
            assertThrows(BusinessException.class, () -> service.changeOwnName(9L, bad), bad);
        }
        assertThrows(BusinessException.class, () -> service.changeOwnName(9L, null));
        verify(userRepository, never()).save(any());
    }

    @Test
    void aLineBreakBecomesASpace() {
        User u = user(User.Role.CUSTOMER, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "Rana\nHaddad");
        assertEquals("Rana Haddad", u.getFullName());
    }

    @Test
    void fiftyCharactersIsAllowed() {
        User u = user(User.Role.CUSTOMER, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "x".repeat(50));
        assertEquals(50, u.getFullName().length());
    }

    @Test
    void theSameNameIsNotSavedAgain() {
        user(User.Role.MERCHANT, User.DriverVerificationStatus.PENDING);
        service.changeOwnName(9L, "Test Merchant");
        verify(userRepository, never()).save(any());
    }

    @Test
    void anUnknownUserIsNotFound() {
        when(userRepository.findByIdForUpdate(9L)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.changeNameByAdmin(9L, "Valid Name"));
    }
}
