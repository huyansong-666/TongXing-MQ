package com.tongji.outing;

import com.tongji.auth.token.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/outings")
@RequiredArgsConstructor
public class OutingController {
    private final OutingService service;
    private final AdmissionGate gate;
    private final JwtService jwtService;

    @GetMapping
    public List<OutingService.Card> list(@AuthenticationPrincipal Jwt jwt,@RequestParam(name="mine",defaultValue="false") boolean mine) {
        return service.list(jwt==null ? -1L : jwtService.extractUserId(jwt),mine);
    }
    @PostMapping
    public Map<String,String> create(@AuthenticationPrincipal Jwt jwt,@RequestBody OutingService.Draft draft) {
        return Map.of("id",service.create(jwtService.extractUserId(jwt),draft));
    }
    @PostMapping("/{id}/reserve")
    public Map<String,String> reserve(@AuthenticationPrincipal Jwt jwt,@PathVariable("id") UUID id) {
        return Map.of("ticket",gate.reserve(id.toString(),jwtService.extractUserId(jwt)));
    }
    @PostMapping("/{id}/{ticket}/confirm")
    public void confirm(@AuthenticationPrincipal Jwt jwt,@PathVariable("id") UUID id,@PathVariable("ticket") UUID ticket) {
        service.confirm(id.toString(),jwtService.extractUserId(jwt),ticket.toString());
    }
    @PostMapping("/{id}/{ticket}/cancel")
    public void cancel(@AuthenticationPrincipal Jwt jwt,@PathVariable("id") UUID id,@PathVariable("ticket") UUID ticket) {
        service.release(id.toString(),jwtService.extractUserId(jwt),ticket.toString(),false);
    }
}
