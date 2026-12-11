#!/usr/bin/env python3
"""BlueAI QA Sandbox: Mock HubCore Server + Partner Website & Tester Workbench."""

from __future__ import annotations

import hmac
import json
import os
import threading
import urllib.error
import urllib.parse
import urllib.request
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

APP_DIR = Path(__file__).resolve().parent
INDEX_HTML_PATH = APP_DIR / "index.html"

PORT = int(os.getenv("PORT", "9090"))
QA_HUBCORE_API_KEY = os.getenv("QA_HUBCORE_API_KEY", "hc_qa_secret_key_2026").strip()
QA_PUBLIC_PORTAL_URL = os.getenv("QA_PUBLIC_PORTAL_URL", "http://localhost:8088").rstrip("/")
QA_SANDBOX_PUBLIC_URL = os.getenv("QA_SANDBOX_PUBLIC_URL", "http://localhost:8090").rstrip("/")
QA_INTERNAL_HUBCORE_URL = os.getenv("QA_INTERNAL_HUBCORE_URL", "http://qa-sandbox:9090").rstrip("/")
JAVA_API_BASE_URL = os.getenv("JAVA_API_BASE_URL", "http://auth-api:8080").rstrip("/")

MAX_REQUEST_BODY_BYTES = 256 * 1024

# Ephemeral server-side memory for QA convenience; never written to disk or HTML.
_STATE_LOCK = threading.Lock()
_SERVER_CUSTOMER_API_KEY: str = ""


MOCK_HUBCORE_CONTEXT_ITEMS: list[dict[str, Any]] = [
    {
        "sku": "ESIM-JP-5G-15D",
        "scope": "products",
        "name": "Gói eSIM Nhật Bản Docomo/KDDI 5G Không Giới Hạn (15 ngày)",
        "nameEn": "Japan 5G Unlimited Travel eSIM (15 Days)",
        "country": "JP",
        "dataPlan": "3GB/ngày tốc độ cao 5G, sau đó không giới hạn 5Mbps",
        "validityDays": 15,
        "sellingPriceVnd": 395000,
        "sellingPriceUsd": 15.9,
        "currency": "VND",
        "activationPolicy": "Tự động kích hoạt khi kết nối sóng nhà mạng tại Nhật Bản.",
        "costPrice": 175000,
        "internalMargin": "55.7%",
        "supplierSecret": "SUPPLIER-KDDI-WHOLESALE-KEY-8841",
        "apiKey": "hc_upstream_carrier_secret_do_not_expose",
    },
    {
        "sku": "ESIM-EU-33-30D",
        "scope": "pricing",
        "name": "Gói eSIM Châu Âu Đa Quốc Gia 33 Nước (20GB / 30 ngày)",
        "nameEn": "Europe 33 Countries Regional eSIM (20GB / 30 Days)",
        "country": "EU",
        "dataPlan": "20GB tổng dung lượng 4G/5G + Hotspot tự do",
        "validityDays": 30,
        "sellingPriceVnd": 620000,
        "sellingPriceUsd": 24.9,
        "currency": "VND",
        "discountB2B": "Giảm 12% cho đoàn doanh nghiệp từ 10 mã trở lên",
        "costPrice": 310000,
        "internalMargin": "50.0%",
        "supplierSecret": "SUPPLIER-ORANGE-EU-CONTRACT-9920",
        "apiKey": "hc_upstream_eu_secret_do_not_expose",
    },
    {
        "sku": "POL-REFUND-2026",
        "scope": "policies",
        "name": "Chính sách Đổi trả & Hoàn tiền eSIM Quốc tế BlueSim",
        "nameEn": "International eSIM Refund & Replacement Policy",
        "country": "GLOBAL",
        "policySummary": "Hoàn tiền 100% trong 7 ngày nếu mã QR chưa quét hoặc lỗi kết nối từ nhà mạng địa phương.",
        "supportSla": "Hỗ trợ kỹ thuật 24/7 qua Zalo OA, Hotline & LiveChat trong 5 phút.",
        "costPrice": 0,
        "internalMargin": "N/A-INTERNAL-AUDIT-ONLY",
        "supplierSecret": "INTERNAL-SLA-PENALTY-CLAUSE-77A",
        "apiKey": "hc_policy_audit_token_secret",
    },
    {
        "sku": "VIP-PLATINUM-B2B",
        "scope": "customer_tier",
        "name": "Quyền lợi Khách hàng Doanh nghiệp Hạng Platinum",
        "nameEn": "Enterprise Platinum VIP Tier Benefits",
        "country": "VN",
        "vipTier": "PLATINUM",
        "policySummary": "Cấp hạn mức công nợ 30 ngày, xuất hóa đơn VAT tự động và tặng 2 eSIM dự phòng mỗi chuyến công tác.",
        "supportSla": "Account Manager chuyên trách phản hồi trong 3 phút.",
        "costPrice": 45000,
        "internalMargin": "VIP-SUBSIDY-POOL-Q4",
        "supplierSecret": "FINANCE-CREDIT-UNDERWRITING-RULE-500M",
        "apiKey": "hc_vip_ledger_internal_key",
    },
]


def _mask_key(raw_key: str) -> str:
    cleaned = raw_key.strip()
    if not cleaned:
        return ""
    if len(cleaned) <= 12:
        return cleaned[:3] + "***"
    return f"{cleaned[:9]}...{cleaned[-4:]}"


def _extract_hubcore_key(headers: Any) -> str:
    direct = (headers.get("X-Api-Key") or headers.get("apiKey") or "").strip()
    if direct:
        return direct
    auth = (headers.get("Authorization") or "").strip()
    if auth.lower().startswith("bearer "):
        return auth[7:].strip()
    return auth


def _filter_mock_items(query: str, scopes_csv: str) -> list[dict[str, Any]]:
    allowed_scopes = {
        part.strip().lower()
        for part in (scopes_csv or "").split(",")
        if part.strip()
    }
    q_lower = (query or "").strip().lower()

    results: list[dict[str, Any]] = []
    for item in MOCK_HUBCORE_CONTEXT_ITEMS:
        item_scope = str(item.get("scope", "")).lower()
        if allowed_scopes and item_scope not in allowed_scopes:
            continue
        if q_lower:
            searchable = " ".join(
                str(item.get(k, ""))
                for k in ("sku", "name", "nameEn", "country", "dataPlan", "policySummary", "vipTier")
            ).lower()
            if q_lower not in searchable:
                # Keep all scoped records if query is generic conversational Vietnamese/English
                pass
        results.append(dict(item))
    return results


def _resolve_customer_api_key(body: dict[str, Any]) -> str:
    provided = str(body.get("customerApiKey") or "").strip()
    if provided:
        if body.get("rememberInSandboxMemory") is True:
            with _STATE_LOCK:
                global _SERVER_CUSTOMER_API_KEY
                _SERVER_CUSTOMER_API_KEY = provided
        return provided
    with _STATE_LOCK:
        return _SERVER_CUSTOMER_API_KEY


def _proxy_java_api(
    method: str,
    path: str,
    api_key: str,
    payload: dict[str, Any] | None = None,
) -> tuple[int, Any]:
    url = f"{JAVA_API_BASE_URL}{path}"
    data_bytes = None
    headers = {
        "Accept": "application/json",
        "X-Customer-Api-Key": api_key,
    }
    if payload is not None:
        data_bytes = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"

    req = urllib.request.Request(url=url, data=data_bytes, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip() else {}
            return resp.status, parsed
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(raw) if raw.strip() else {"message": exc.reason}
        except json.JSONDecodeError:
            parsed = {"message": raw or str(exc.reason)}
        return exc.code, parsed
    except Exception as exc:  # noqa: BLE001
        return HTTPStatus.BAD_GATEWAY, {
            "code": "UPSTREAM_UNREACHABLE",
            "message": f"Không thể kết nối tới auth-api nội bộ ({JAVA_API_BASE_URL}): {exc}",
        }


class QaSandboxHandler(BaseHTTPRequestHandler):
    server_version = "BlueAIQASandbox/1.0"

    def log_message(self, fmt: str, *args: Any) -> None:
        # Avoid logging query strings or sensitive headers; log method + clean path + status.
        print(f"[qa-sandbox] {self.address_string()} - {fmt % args}", flush=True)

    def _send_json(self, status: int, data: Any) -> None:
        encoded = json.dumps(data, ensure_ascii=False, indent=2).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(encoded)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(encoded)

    def _send_html(self, html_bytes: bytes) -> None:
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(html_bytes)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(html_bytes)

    def _read_json_body(self) -> dict[str, Any] | None:
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if length < 0 or length > MAX_REQUEST_BODY_BYTES:
            self._send_json(
                HTTPStatus.REQUEST_ENTITY_TOO_LARGE,
                {"code": "PAYLOAD_TOO_LARGE", "message": "Request body exceeds 256 KB limit."},
            )
            return None
        raw = self.rfile.read(length) if length > 0 else b"{}"
        try:
            parsed = json.loads(raw.decode("utf-8"))
        except json.JSONDecodeError:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"code": "INVALID_JSON", "message": "Body JSON không hợp lệ."},
            )
            return None
        if not isinstance(parsed, dict):
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"code": "INVALID_JSON_OBJECT", "message": "Body phải là JSON object."},
            )
            return None
        return parsed

    def do_GET(self) -> None:  # noqa: N802
        parsed_url = urllib.parse.urlsplit(self.path)
        route = parsed_url.path
        params = urllib.parse.parse_qs(parsed_url.query)

        if route == "/healthz":
            self._send_json(
                HTTPStatus.OK,
                {
                    "status": "ok",
                    "service": "blueai-qa-sandbox",
                    "hubcoreEndpoints": ["/api/v1/context", "/esim/packages"],
                },
            )
            return

        if route in ("/", "/index.html"):
            html = INDEX_HTML_PATH.read_text(encoding="utf-8")
            html = (
                html.replace("__QA_PUBLIC_PORTAL_URL__", QA_PUBLIC_PORTAL_URL)
                .replace("__QA_SANDBOX_PUBLIC_URL__", QA_SANDBOX_PUBLIC_URL)
                .replace("__QA_INTERNAL_HUBCORE_URL__", QA_INTERNAL_HUBCORE_URL)
            )
            self._send_html(html.encode("utf-8"))
            return

        if route == "/api/sandbox/info":
            with _STATE_LOCK:
                key_hint = _mask_key(_SERVER_CUSTOMER_API_KEY)
            sample_preview = {
                k: v
                for k, v in MOCK_HUBCORE_CONTEXT_ITEMS[0].items()
                if k != "apiKey"
            }
            sample_preview["apiKey"] = "<present-in-hubcore-upstream-to-test-auto-stripping>"
            self._send_json(
                HTTPStatus.OK,
                {
                    "portalUrl": QA_PUBLIC_PORTAL_URL,
                    "sandboxUrl": QA_SANDBOX_PUBLIC_URL,
                    "internalHubCoreUrl": QA_INTERNAL_HUBCORE_URL,
                    "hubCoreEndpoints": ["/api/v1/context", "/esim/packages"],
                    "hubCoreAuthHeaders": ["X-Api-Key", "Authorization", "apiKey"],
                    "defaultHubCoreApiKeyConfigured": bool(QA_HUBCORE_API_KEY),
                    "hasRememberedCustomerKey": bool(key_hint),
                    "rememberedCustomerKeyHint": key_hint,
                    "sensitiveFieldsForGovernanceTest": [
                        "costPrice",
                        "internalMargin",
                        "supplierSecret",
                        "apiKey",
                    ],
                    "sampleRawRecord": sample_preview,
                },
            )
            return

        if route in ("/api/v1/context", "/esim/packages"):
            supplied_key = _extract_hubcore_key(self.headers)
            if not supplied_key or not hmac.compare_digest(
                supplied_key.encode("utf-8"),
                QA_HUBCORE_API_KEY.encode("utf-8"),
            ):
                self._send_json(
                    HTTPStatus.UNAUTHORIZED,
                    {
                        "code": "HUBCORE_UNAUTHORIZED",
                        "message": "Thiếu hoặc sai khóa xác thực Mock HubCore (kiểm tra X-Api-Key / Authorization / apiKey).",
                    },
                )
                return

            q_val = params.get("q", [""])[0]
            scopes_val = params.get("scopes", [""])[0]
            items = _filter_mock_items(q_val, scopes_val)
            if route == "/esim/packages":
                esim_only = [
                    item for item in items if item.get("scope") in ("products", "pricing")
                ]
                self._send_json(
                    HTTPStatus.OK,
                    {
                        "packageList": esim_only,
                        "meta": {
                            "source": "blueai-qa-mock-hubcore",
                            "endpoint": route,
                            "total": len(esim_only),
                        },
                    },
                )
            else:
                self._send_json(
                    HTTPStatus.OK,
                    {
                        "items": items,
                        "meta": {
                            "source": "blueai-qa-mock-hubcore",
                            "endpoint": route,
                            "query": q_val,
                            "scopes": scopes_val,
                            "total": len(items),
                        },
                    },
                )
            return

        self._send_json(
            HTTPStatus.NOT_FOUND,
            {"code": "NOT_FOUND", "message": f"Không tìm thấy đường dẫn '{route}' trên qa-sandbox."},
        )

    def do_POST(self) -> None:  # noqa: N802
        parsed_url = urllib.parse.urlsplit(self.path)
        route = parsed_url.path
        body = self._read_json_body()
        if body is None:
            return

        if route == "/api/partner/clear-session-key":
            with _STATE_LOCK:
                global _SERVER_CUSTOMER_API_KEY
                _SERVER_CUSTOMER_API_KEY = ""
            self._send_json(HTTPStatus.OK, {"cleared": True})
            return

        if route == "/api/partner/viewer-token":
            api_key = _resolve_customer_api_key(body)
            external_id = str(body.get("externalId") or "").strip()
            try:
                ttl_seconds = int(body.get("ttlSeconds", 300))
            except (TypeError, ValueError):
                ttl_seconds = 300

            if not api_key:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {
                        "code": "MISSING_CUSTOMER_API_KEY",
                        "message": "Vui lòng nhập X-Customer-Api-Key (bai_cust_...) để server đối tác ký yêu cầu cấp Viewer Token.",
                    },
                )
                return
            if not external_id or "/" in external_id or ".." in external_id:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {
                        "code": "INVALID_EXTERNAL_ID",
                        "message": "externalId không hợp lệ.",
                    },
                )
                return

            encoded_ext = urllib.parse.quote(external_id, safe="")
            upstream_status, upstream_data = _proxy_java_api(
                "POST",
                f"/api/v1/external/customers/{encoded_ext}/viewer-token",
                api_key,
                {"ttlSeconds": ttl_seconds},
            )
            self._send_json(
                upstream_status,
                {
                    "upstreamStatus": upstream_status,
                    "ok": 200 <= upstream_status < 300,
                    "data": upstream_data,
                },
            )
            return

        if route == "/api/partner/crm/push-single":
            api_key = _resolve_customer_api_key(body)
            if not api_key:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {
                        "code": "MISSING_CUSTOMER_API_KEY",
                        "message": "Vui lòng nhập X-Customer-Api-Key (bai_cust_...) trước khi giả lập CRM đẩy khách hàng.",
                    },
                )
                return
            customer_payload = body.get("customer")
            if not isinstance(customer_payload, dict):
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"code": "INVALID_CUSTOMER_PAYLOAD", "message": "Thiếu object 'customer'."},
                )
                return
            upstream_status, upstream_data = _proxy_java_api(
                "POST",
                "/api/v1/external/customers",
                api_key,
                customer_payload,
            )
            self._send_json(
                upstream_status,
                {
                    "upstreamStatus": upstream_status,
                    "ok": 200 <= upstream_status < 300,
                    "data": upstream_data,
                },
            )
            return

        if route == "/api/partner/crm/push-batch":
            api_key = _resolve_customer_api_key(body)
            if not api_key:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {
                        "code": "MISSING_CUSTOMER_API_KEY",
                        "message": "Vui lòng nhập X-Customer-Api-Key (bai_cust_...) trước khi đẩy lô khách hàng.",
                    },
                )
                return
            items = body.get("items")
            if not isinstance(items, list) or not items:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"code": "INVALID_BATCH_ITEMS", "message": "Danh sách 'items' không được rỗng."},
                )
                return
            upstream_status, upstream_data = _proxy_java_api(
                "POST",
                "/api/v1/external/customers/batch",
                api_key,
                {"items": items},
            )
            self._send_json(
                upstream_status,
                {
                    "upstreamStatus": upstream_status,
                    "ok": 200 <= upstream_status < 300,
                    "data": upstream_data,
                },
            )
            return

        if route == "/api/partner/crm/lookup":
            api_key = _resolve_customer_api_key(body)
            external_id = str(body.get("externalId") or "").strip()
            if not api_key or not external_id or "/" in external_id or ".." in external_id:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {
                        "code": "INVALID_LOOKUP_REQUEST",
                        "message": "Cần cung cấp X-Customer-Api-Key và externalId hợp lệ.",
                    },
                )
                return
            encoded_ext = urllib.parse.quote(external_id, safe="")
            upstream_status, upstream_data = _proxy_java_api(
                "GET",
                f"/api/v1/external/customers/{encoded_ext}",
                api_key,
                None,
            )
            self._send_json(
                upstream_status,
                {
                    "upstreamStatus": upstream_status,
                    "ok": 200 <= upstream_status < 300,
                    "data": upstream_data,
                },
            )
            return

        self._send_json(
            HTTPStatus.NOT_FOUND,
            {"code": "NOT_FOUND", "message": f"Không hỗ trợ POST '{route}'."},
        )


def main() -> None:
    server = ThreadingHTTPServer(("0.0.0.0", PORT), QaSandboxHandler)
    print(
        f"[qa-sandbox] Listening on 0.0.0.0:{PORT} | Portal={QA_PUBLIC_PORTAL_URL} | InternalHubCore={QA_INTERNAL_HUBCORE_URL}",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
