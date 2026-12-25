package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import org.springframework.mock.web.MockMultipartFile;

import com.faster.backend.entity.User;
import com.faster.backend.exception.BusinessException;
import com.faster.backend.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class ProfilePhotoServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private FileStorageService files;
    @InjectMocks private ProfilePhotoService service;

    private final MockMultipartFile image =
            new MockMultipartFile("image", "me.jpg", "image/jpeg", new byte[] { 1 });

    private User user(User.Role role, String photo) {
        User u = User.builder().id(5L).fullName("Karim").role(role).build();
        u.setPhotoUrl(photo);
        when(userRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void aStoreAndADriverCanSetAPictureAndTheOldOneIsDeleted() {
        for (User.Role role : new User.Role[] { User.Role.MERCHANT, User.Role.DRIVER }) {
            User u = user(role, "/uploads/profiles/old.jpg");
            when(files.saveImage(image, "profiles")).thenReturn("/uploads/profiles/new.jpg");

            service.upload(5L, image);

            assertEquals("/uploads/profiles/new.jpg", u.getPhotoUrl());
        }
        verify(files, org.mockito.Mockito.times(2)).deleteImage("/uploads/profiles/old.jpg");
    }

    @Test
    void aCustomerHasNoProfilePicture() {
        user(User.Role.CUSTOMER, null);
        assertThrows(BusinessException.class, () -> service.upload(5L, image));
        verify(files, never()).saveImage(any(), any());
    }

    @Test
    void removingDeletesTheFile() {
        User u = user(User.Role.DRIVER, "/uploads/profiles/old.jpg");

        service.remove(5L);

        assertNull(u.getPhotoUrl());
        verify(files).deleteImage("/uploads/profiles/old.jpg");
    }
}
