package com.example.userservice.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.userservice.dto.UpdateProfileDto;
import com.example.userservice.model.User;
import com.example.userservice.repository.UserProfileRepository;
import com.example.userservice.repository.UserRepository;
import com.example.userservice.service.UserService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** STD-026 (Batch 9H): user-service errors use {timestamp,status,error,code,message,path,requestId} + X-Request-ID. */
class ErrorEnvelopeContractTest {
    @RestController
    static class Probe {
        @GetMapping("/probe/business") String business() { throw new UserBusinessException("Email đã tồn tại"); }
        @GetMapping("/probe/points") String points() { throw new IllegalArgumentException("secret-host"); }
        @GetMapping("/probe/phone") String phone() {
            var users = mock(UserRepository.class);
            var id = UUID.randomUUID();
            when(users.findById(id)).thenReturn(Optional.of(User.builder().id(id).build()));
            var dto = new UpdateProfileDto();
            dto.setPhone("abc12");
            new UserService(users, mock(UserProfileRepository.class), null, null).updateUserProfile(id, dto);
            return "saved";
        }
        @GetMapping("/probe/bug") String bug() { throw new RuntimeException("secret-host"); }
    }

    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();

    void envelope(String path, int status, String code, String message) throws Exception {
        var result = mvc.perform(get(path)).andExpect(status().is(status))
                .andExpect(jsonPath("$.timestamp").isNotEmpty()).andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.error").isNotEmpty()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").value(message)).andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.requestId").isNotEmpty()).andReturn();
        String header = result.getResponse().getHeader("X-Request-ID");
        assertThat(header).isNotBlank();
        assertThat(result.getResponse().getContentAsString()).contains("\"requestId\":\"" + header + "\"").doesNotContain("secret-host");
    }

    @Test void errorsCarryTheStandardEnvelope() throws Exception {
        envelope("/probe/business", 401, "UNAUTHORIZED", "Email đã tồn tại");
        envelope("/probe/points", 400, "INVALID_REQUEST", "Invalid request or insufficient points");
        envelope("/probe/phone", 400, "INVALID_REQUEST",
                "Số điện thoại không hợp lệ: chỉ gồm 7 đến 15 chữ số, có thể bắt đầu bằng dấu +, hoặc để trống");
        envelope("/probe/bug", 500, "INTERNAL_ERROR", "Internal server error");
    }
}
