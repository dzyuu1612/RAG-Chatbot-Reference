"""Extract structured segments and text from supported uploaded document formats."""

import csv
import io
import re
from dataclasses import dataclass, field

from docx import Document as DocxDocument
from docx.table import Table
from docx.text.paragraph import Paragraph
from pypdf import PdfReader

MAX_DOCUMENT_BYTES = 20 * 1024 * 1024
_CONTEXT_PREFIX_MAX_CHARS = 180
_DOCX_HEADER_MAX_CHARS = 80
_CSV_PRIORITY_COLUMNS = (
    "country_vi",
    "country_en",
    "title",
    "name",
    "sku",
    "category",
    "id",
)
_DOCX_MIME_TYPE = (
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
)


@dataclass(frozen=True)
class ParsedSegment:
    """A semantically bounded segment extracted from a user document."""

    text: str
    metadata: dict[str, object] = field(default_factory=dict)
    context_prefix: str = ""
    preserve_whole: bool = False


def extract_segments(
    content: bytes, content_type: str, filename: str
) -> list[ParsedSegment]:
    """Parse supported documents into segments preserving structure and context."""
    if not content or len(content) > MAX_DOCUMENT_BYTES:
        raise ValueError("Document size is outside the supported limit.")
    lowered = filename.lower()
    if content_type == "text/markdown" or lowered.endswith(".md"):
        return _extract_md_segments(content)
    if content_type == "text/plain" or lowered.endswith(".txt"):
        return _extract_txt_segments(content)
    if content_type == "text/csv" or lowered.endswith(".csv"):
        return _extract_csv_segments(content)
    if content_type == "application/pdf" or lowered.endswith(".pdf"):
        return _extract_pdf_segments(content)
    if content_type == _DOCX_MIME_TYPE or lowered.endswith(".docx"):
        return _extract_docx_segments(content)
    raise ValueError(f"Unsupported document type: {content_type}")


def extract_text(content: bytes, content_type: str, filename: str) -> str:
    """Extract flat text while keeping backward compatibility across callers."""
    return "\n\n".join(
        segment.text for segment in extract_segments(content, content_type, filename)
    )


def _truncate_prefix(value: str, limit: int = _CONTEXT_PREFIX_MAX_CHARS) -> str:
    return value[:limit].strip()


def _build_row_context_prefix(
    pairs: list[tuple[str, str]], section: str = ""
) -> str:
    by_lower_name: dict[str, tuple[str, str]] = {}
    for col, val in pairs:
        lowered = col.strip().lower()
        if lowered and lowered not in by_lower_name:
            by_lower_name[lowered] = (col, val)

    selected: list[tuple[str, str]] = []
    for key in _CSV_PRIORITY_COLUMNS:
        if key in by_lower_name:
            selected.append(by_lower_name[key])
            if len(selected) == 3:
                break
    if not selected:
        selected = pairs[:2]

    ident = " | ".join(f"{col}: {val}" for col, val in selected if val)
    if section and ident:
        return _truncate_prefix(f"{section} | {ident}")
    return _truncate_prefix(section or ident)


def _extract_txt_segments(content: bytes) -> list[ParsedSegment]:
    decoded = content.decode("utf-8-sig")
    if not decoded.strip():
        raise ValueError("Text document is empty.")
    return [ParsedSegment(text=decoded, preserve_whole=False)]


def _extract_md_segments(content: bytes) -> list[ParsedSegment]:
    decoded = content.decode("utf-8-sig")
    if not decoded.strip():
        raise ValueError("Markdown document is empty.")

    segments: list[ParsedSegment] = []
    heading_stack: list[tuple[int, str]] = []
    buffer: list[str] = []
    fence_char: str | None = None
    fence_len = 0

    def flush() -> None:
        text = "\n".join(buffer).strip()
        buffer.clear()
        if not text:
            return
        heading_path = " > ".join(title for _, title in heading_stack)
        metadata: dict[str, object] = {"section": heading_path} if heading_path else {}
        segments.append(
            ParsedSegment(
                text=text,
                metadata=metadata,
                context_prefix=_truncate_prefix(heading_path),
                preserve_whole=False,
            )
        )

    for line in decoded.splitlines():
        stripped = line.lstrip()
        if fence_char is None:
            fence_open = re.match(r"^(`{3,}|~{3,})", stripped)
            if fence_open:
                fence_char = fence_open.group(1)[0]
                fence_len = len(fence_open.group(1))
                buffer.append(line)
                continue
            heading_match = re.match(r"^(#{1,6})\s+(.+?)\s*$", line.strip())
            if heading_match:
                title = re.sub(r"\s+#+\s*$", "", heading_match.group(2)).strip()
                if title:
                    flush()
                    level = len(heading_match.group(1))
                    while heading_stack and heading_stack[-1][0] >= level:
                        heading_stack.pop()
                    heading_stack.append((level, title))
                    buffer.append(line)
                    continue
        else:
            if re.match(rf"^{re.escape(fence_char)}{{{fence_len},}}\s*$", stripped):
                fence_char = None
                fence_len = 0
        buffer.append(line)

    flush()
    if not segments:
        raise ValueError("Markdown document is empty.")
    return segments


def _detect_csv_dialect(decoded: str) -> type[csv.Dialect] | csv.Dialect:
    sample = decoded[:8192]
    delimiters = ",;\t|"
    header_line = next((line for line in decoded.splitlines() if line.strip()), "")
    try:
        dialect = csv.Sniffer().sniff(sample, delimiters=delimiters)
    except csv.Error:
        dialect = csv.excel

    if dialect.delimiter not in header_line:
        header_candidates = [d for d in delimiters if d in header_line]
        if header_candidates:
            try:
                header_dialect = csv.Sniffer().sniff(
                    header_line, delimiters="".join(header_candidates)
                )
                if header_dialect.delimiter in header_line:
                    return header_dialect
            except csv.Error:
                pass
            return type(
                "_CsvHeaderDialect",
                (csv.excel,),
                {"delimiter": header_candidates[0]},
            )
        return csv.excel
    return dialect


def _extract_csv_segments(content: bytes) -> list[ParsedSegment]:
    decoded = content.decode("utf-8-sig")
    if not decoded.strip():
        raise ValueError("CSV document is empty.")

    dialect = _detect_csv_dialect(decoded)
    reader = csv.reader(io.StringIO(decoded), dialect)
    try:
        raw_headers = next(reader)
    except StopIteration as error:
        raise ValueError("CSV document is empty.") from error

    headers = [
        header.strip() or f"column_{index + 1}"
        for index, header in enumerate(raw_headers)
    ]
    if not headers or not any(header.strip() for header in raw_headers):
        raise ValueError("CSV document must have a header row.")

    segments: list[ParsedSegment] = []
    for row_number, row in enumerate(reader, start=1):
        if not any(value.strip() for value in row):
            continue
        if len(row) > len(headers):
            headers.extend(
                f"column_{index + 1}" for index in range(len(headers), len(row))
            )
        pairs = [
            (headers[index], value.strip())
            for index, value in enumerate(row)
            if value.strip()
        ]
        fields = [f"{col}: {val}" for col, val in pairs]
        record = f"CSV row {row_number}\n" + "\n".join(fields)
        segments.append(
            ParsedSegment(
                text=record,
                metadata={"csv_row": row_number},
                context_prefix=_build_row_context_prefix(pairs),
                preserve_whole=True,
            )
        )

    if not segments:
        raise ValueError("CSV document must contain at least one data row.")
    return segments


def _extract_pdf_segments(content: bytes) -> list[ParsedSegment]:
    segments: list[ParsedSegment] = []
    for page_number, page in enumerate(PdfReader(io.BytesIO(content)).pages, start=1):
        raw_text = page.extract_text() or ""
        normalized = raw_text.replace("\r\n", "\n").replace("\r", "\n")
        lines = [line.rstrip() for line in normalized.split("\n")]
        cleaned = re.sub(r"\n{3,}", "\n\n", "\n".join(lines).strip())
        if not cleaned:
            continue
        segments.append(
            ParsedSegment(
                text=cleaned,
                metadata={"page": page_number},
                context_prefix=f"Page {page_number}",
                preserve_whole=False,
            )
        )
    if not segments:
        raise ValueError("PDF document contains no extractable text.")
    return segments


def _docx_heading_level(paragraph: Paragraph) -> int | None:
    style = paragraph.style
    if style is None or not style.name:
        return None
    name = style.name.strip().lower()
    if name == "title":
        return 0
    match = re.match(r"^heading\s+(\d+)$", name)
    if match:
        return int(match.group(1))
    return None


def _extract_docx_table_rows(table: Table) -> list[list[str]]:
    rows: list[list[str]] = []
    for row in table.rows:
        seen_tc: set[object] = set()
        cells: list[str] = []
        for cell in row.cells:
            if cell._tc in seen_tc:
                continue
            seen_tc.add(cell._tc)
            cells.append(" ".join(cell.text.split()))
        if any(cells):
            rows.append(cells)
    return rows


def _is_structured_table(rows: list[list[str]]) -> bool:
    if len(rows) < 2:
        return False
    non_empty_headers = [cell for cell in rows[0] if cell]
    if len(non_empty_headers) < 2:
        return False
    if any(len(cell) > _DOCX_HEADER_MAX_CHARS for cell in non_empty_headers):
        return False
    return len(set(non_empty_headers)) >= 2


def _extract_docx_segments(content: bytes) -> list[ParsedSegment]:
    doc = DocxDocument(io.BytesIO(content))
    segments: list[ParsedSegment] = []
    heading_stack: list[tuple[int, str]] = []
    prose_buffer: list[str] = []

    def current_heading_path() -> str:
        return " > ".join(title for _, title in heading_stack)

    def flush_prose() -> None:
        text = "\n".join(prose_buffer).strip()
        prose_buffer.clear()
        if not text:
            return
        heading_path = current_heading_path()
        metadata: dict[str, object] = {"section": heading_path} if heading_path else {}
        segments.append(
            ParsedSegment(
                text=text,
                metadata=metadata,
                context_prefix=heading_path[:_CONTEXT_PREFIX_MAX_CHARS],
                preserve_whole=False,
            )
        )

    for block in doc.iter_inner_content():
        if isinstance(block, Paragraph):
            text = block.text.strip()
            if not text:
                continue
            level = _docx_heading_level(block)
            if level is not None:
                flush_prose()
                while heading_stack and heading_stack[-1][0] >= level:
                    heading_stack.pop()
                heading_stack.append((level, text))
            prose_buffer.append(text)
        elif isinstance(block, Table):
            rows = _extract_docx_table_rows(block)
            if not rows:
                continue
            if _is_structured_table(rows):
                flush_prose()
                heading_path = current_heading_path()
                headers = rows[0]
                for idx, row in enumerate(rows[1:], start=1):
                    pairs = [
                        (
                            headers[col_idx]
                            if col_idx < len(headers) and headers[col_idx]
                            else f"column_{col_idx + 1}",
                            value,
                        )
                        for col_idx, value in enumerate(row)
                        if value
                    ]
                    if not pairs:
                        continue
                    fields = [f"{col}: {val}" for col, val in pairs]
                    header_banner = f"[{heading_path}]\n" if heading_path else ""
                    record = f"{header_banner}Table row {idx}\n" + "\n".join(fields)
                    metadata: dict[str, object] = {"table_row": idx}
                    if heading_path:
                        metadata["section"] = heading_path
                    segments.append(
                        ParsedSegment(
                            text=record,
                            metadata=metadata,
                            context_prefix=_build_row_context_prefix(
                                pairs, section=heading_path
                            ),
                            preserve_whole=True,
                        )
                    )
            else:
                for row in rows:
                    line = " | ".join(cell for cell in row if cell)
                    if line:
                        prose_buffer.append(line)

    flush_prose()
    if not segments:
        raise ValueError("DOCX document contains no extractable text.")
    return segments
