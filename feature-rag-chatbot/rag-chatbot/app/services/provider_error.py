"""Return bounded diagnostics without exposing provider payloads or credentials."""

from fastapi import HTTPException

from app.views.api_views import format_http_error


def provider_http_error(error: Exception, fallback_status: int) -> HTTPException:
    message = str(error).upper()
    if "429" in message or "RESOURCE_EXHAUSTED" in message:
        return format_http_error(
            status_code=429,
            detail="AI provider rate limit reached.",
            headers={"Retry-After": "60"},
        )
    return format_http_error(
        status_code=fallback_status,
        detail="AI provider request could not be completed.",
    )
