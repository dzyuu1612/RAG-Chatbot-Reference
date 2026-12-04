package com.blueai.controller.customer;

import com.blueai.config.customer.CustomerApiKeyAuthFilter;
import com.blueai.service.customer.CustomerEmbedService;
import com.blueai.view.customer.CustomerEmbedCollectRequest;
import com.blueai.view.customer.CustomerEmbedCollectResponse;
import com.blueai.view.customer.CustomerEmbedConfigView;
import com.blueai.view.customer.CustomerView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
public class CustomerEmbedController {

    private static final String EMBED_SCRIPT_JS = """
            (() => {
              const script = document.currentScript;
              if (!script || script.dataset.blueAiCustomerMounted === 'true') return;
              script.dataset.blueAiCustomerMounted = 'true';
              const embedKey = script.dataset.embedKey;
              if (!embedKey) return;
              const mode = script.dataset.mode === 'profile' ? 'profile' : 'capture';
              const apiBase = (script.dataset.apiBase || new URL(script.src, window.location.href).origin).replace(/\\/$/, '');
              const primary = script.dataset.primaryColor || '#1e4fd8';
              const host = document.createElement('div');
              script.insertAdjacentElement('afterend', host);
              const root = host.attachShadow({ mode: 'open' });
              const card = document.createElement('div');
              card.style.cssText = 'font-family:system-ui,sans-serif;border:1px solid #e2e8f0;border-radius:16px;padding:16px;background:#fff;max-width:420px;color:#0f172a;';
              root.appendChild(card);
              if (mode === 'profile') {
                const externalId = script.dataset.externalId || '';
                const apiToken = script.dataset.apiToken || '';
                const status = document.createElement('p');
                status.textContent = 'Đang tải hồ sơ khách hàng...';
                card.appendChild(status);
                fetch(`${apiBase}/api/v1/embed/customers/${encodeURIComponent(embedKey)}/profile?externalId=${encodeURIComponent(externalId)}`, {
                  headers: apiToken ? { 'X-Customer-Api-Key': apiToken } : {}
                }).then(r => r.ok ? r.json() : Promise.reject(r.status)).then(profile => {
                  card.replaceChildren();
                  const title = document.createElement('h4');
                  title.style.margin = '0 0 8px';
                  title.textContent = profile.fullName || profile.externalId || 'Khách hàng';
                  const meta = document.createElement('p');
                  meta.style.margin = '0';
                  meta.textContent = [profile.email, profile.phone, profile.company].filter(Boolean).join(' • ');
                  card.append(title, meta);
                }).catch(() => { status.textContent = 'Không thể tải thông tin khách hàng.'; });
              } else {
                const form = document.createElement('form');
                const mkInput = (name, placeholder, type = 'text') => {
                  const input = document.createElement('input');
                  input.name = name;
                  input.type = type;
                  input.placeholder = placeholder;
                  input.style.cssText = 'display:block;width:100%;box-sizing:border-box;margin:0 0 8px;padding:8px 10px;border:1px solid #cbd5e1;border-radius:10px;';
                  return input;
                };
                const nameInput = mkInput('fullName', 'Họ và tên');
                const emailInput = mkInput('email', 'Email', 'email');
                const phoneInput = mkInput('phone', 'Số điện thoại');
                const msgInput = mkInput('message', 'Nhu cầu tư vấn');
                const btn = document.createElement('button');
                btn.type = 'submit';
                btn.textContent = 'Gửi thông tin';
                btn.style.cssText = `border:0;border-radius:10px;padding:9px 14px;color:#fff;background:${primary};cursor:pointer;font-weight:600;`;
                const feedback = document.createElement('p');
                feedback.style.margin = '8px 0 0';
                form.append(nameInput, emailInput, phoneInput, msgInput, btn, feedback);
                form.addEventListener('submit', (e) => {
                  e.preventDefault();
                  fetch(`${apiBase}/api/v1/embed/customers/${encodeURIComponent(embedKey)}/collect`, {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({
                      externalId: script.dataset.externalId || undefined,
                      fullName: nameInput.value,
                      email: emailInput.value,
                      phone: phoneInput.value,
                      message: msgInput.value,
                      sourceUrl: window.location.href
                    })
                  }).then(r => {
                    feedback.textContent = r.ok ? 'Đã ghi nhận thông tin!' : 'Gửi thất bại, vui lòng thử lại.';
                  }).catch(() => { feedback.textContent = 'Lỗi kết nối.'; });
                });
                card.appendChild(form);
              }
            })();
            """;

    private final CustomerEmbedService embedService;

    public CustomerEmbedController(CustomerEmbedService embedService) {
        this.embedService = embedService;
    }

    @GetMapping("/api/v1/embed/customers/{embedPublicKey}/config")
    public CustomerEmbedConfigView config(
            @PathVariable("embedPublicKey") String embedPublicKey,
            HttpServletRequest request
    ) {
        return embedService.getConfig(embedPublicKey, request.getHeader("Origin"));
    }

    @PostMapping("/api/v1/embed/customers/{embedPublicKey}/collect")
    public CustomerEmbedCollectResponse collect(
            @PathVariable("embedPublicKey") String embedPublicKey,
            @Valid @RequestBody CustomerEmbedCollectRequest body,
            HttpServletRequest request
    ) {
        return embedService.collect(
                embedPublicKey,
                request.getHeader("Origin"),
                request.getHeader("Referer"),
                body
        );
    }

    @GetMapping("/api/v1/embed/customers/{embedPublicKey}/profile")
    public ResponseEntity<CustomerView> profile(
            @PathVariable("embedPublicKey") String embedPublicKey,
            @RequestParam(name = "externalId", required = false) String externalId,
            @RequestParam(name = "apiToken", required = false) String apiTokenParam,
            @RequestParam(name = "token", required = false) String tokenParam,
            HttpServletRequest request
    ) {
        String resolvedToken = resolveEmbedReadToken(request, apiTokenParam, tokenParam);
        CustomerView view = embedService.getProfile(
                embedPublicKey,
                externalId,
                resolvedToken,
                request.getHeader("Origin")
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(view);
    }

    @GetMapping(value = "/customer-embed.js", produces = "application/javascript;charset=UTF-8")
    public ResponseEntity<String> embedScript() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .contentType(MediaType.parseMediaType("application/javascript;charset=UTF-8"))
                .body(EMBED_SCRIPT_JS);
    }

    private static String resolveEmbedReadToken(
            HttpServletRequest request,
            String apiTokenParam,
            String tokenParam
    ) {
        String fromStandardHeaders = CustomerApiKeyAuthFilter.resolveApiKey(request);
        if (fromStandardHeaders != null && !fromStandardHeaders.isBlank()) {
            return fromStandardHeaders;
        }
        String embedHeader = request.getHeader("X-Embed-Api-Token");
        if (embedHeader != null && !embedHeader.isBlank()) {
            return embedHeader.trim();
        }
        String apiTokenHeader = request.getHeader("X-Api-Token");
        if (apiTokenHeader != null && !apiTokenHeader.isBlank()) {
            return apiTokenHeader.trim();
        }
        if (apiTokenParam != null && !apiTokenParam.isBlank()) {
            return apiTokenParam.trim();
        }
        if (tokenParam != null && !tokenParam.isBlank()) {
            return tokenParam.trim();
        }
        return null;
    }
}
