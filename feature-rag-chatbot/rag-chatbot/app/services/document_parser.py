"""Extract text from supported uploaded document formats with decompression bounds."""

import csv
import io
import zipfile

from docx import Document as DocxDocument
from pypdf import PdfReader

MAX_DOCUMENT_BYTES = 20 * 1024 * 1024
MAX_PDF_PAGES = 500
MAX_EXTRACTED_CHARS = 1_500_000
MAX_CHUNKS_PER_DOCUMENT = 1_500
MAX_DOCX_ENTRIES = 2048
MAX_DOCX_EXPANDED_BYTES = 64 * 1024 * 1024
MAX_DOCX_ENTRY_BYTES = 16 * 1024 * 1024
DOCX_CONTENT_TYPE = (
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
)


def extract_text(content: bytes, content_type: str, filename: str) -> str:
    if not content or len(content) > MAX_DOCUMENT_BYTES:
        raise ValueError("Document size is outside the supported limit.")
    lowered = filename.lower()
    if content_type in {"text/plain", "text/markdown"} or lowered.endswith(
        (".txt", ".md")
    ):
        decoded = content.decode("utf-8-sig")
        if len(decoded) > MAX_EXTRACTED_CHARS:
            raise ValueError(
                f"Extracted document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
            )
        return decoded
    if content_type == "text/csv" or lowered.endswith(".csv"):
        return _extract_csv_text(content)
    if content_type == "application/pdf" or lowered.endswith(".pdf"):
        return _extract_pdf_text(content)
    if content_type == DOCX_CONTENT_TYPE or lowered.endswith(".docx"):
        return _extract_docx_text(content)
    raise ValueError(f"Unsupported document type: {content_type}")


def _extract_pdf_text(content: bytes) -> str:
    reader = PdfReader(io.BytesIO(content))
    if getattr(reader, "is_encrypted", False):
        raise ValueError("Encrypted PDF documents are not supported.")
    if len(reader.pages) > MAX_PDF_PAGES:
        raise ValueError(f"PDF exceeds the {MAX_PDF_PAGES}-page limit.")

    parts: list[str] = []
    total_chars = 0
    for page_index, page in enumerate(reader.pages, start=1):
        if page_index > MAX_PDF_PAGES:
            raise ValueError(f"PDF exceeds the {MAX_PDF_PAGES}-page limit.")
        page_text = page.extract_text() or ""
        total_chars += len(page_text) + (1 if parts else 0)
        if total_chars > MAX_EXTRACTED_CHARS:
            raise ValueError(
                f"Extracted document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
            )
        parts.append(page_text)
    return "\n".join(parts)


def _is_safe_zip_entry_name(name: str) -> bool:
    if not name or name.startswith("/") or "\\" in name or ":" in name:
        return False
    if any(ord(ch) < 32 or ord(ch) == 127 for ch in name):
        return False
    for segment in name.split("/"):
        if segment in {".", ".."}:
            return False
    return True


def _validate_docx_archive(content: bytes) -> None:
    seen_names: set[str] = set()
    total_expanded = 0
    try:
        with zipfile.ZipFile(io.BytesIO(content)) as archive:
            infos = archive.infolist()
            if len(infos) > MAX_DOCX_ENTRIES:
                raise ValueError("DOCX archive exceeds maximum entry count.")
            for info in infos:
                name = info.filename
                if (
                    name in seen_names
                    or len(seen_names) >= MAX_DOCX_ENTRIES
                    or not _is_safe_zip_entry_name(name)
                ):
                    raise ValueError("DOCX archive contains invalid entry names.")
                seen_names.add(name)
                lowered_name = name.lower()
                if lowered_name.endswith("vbaproject.bin") or lowered_name.startswith(
                    "word/embeddings/"
                ):
                    raise ValueError(
                        "Macros and embedded objects are not supported in DOCX files."
                    )
                if info.file_size < 0 or info.file_size > MAX_DOCX_ENTRY_BYTES:
                    raise ValueError("DOCX archive entry exceeds safe extraction limits.")
                if info.is_dir():
                    continue
                inspect_xml = lowered_name.startswith("word/") and lowered_name.endswith(
                    ".xml"
                ) or lowered_name.endswith((".xml", ".rels"))
                entry_bytes = 0
                prev_tail = b""
                with archive.open(info) as stream:
                    while True:
                        chunk = stream.read(8192)
                        if not chunk:
                            break
                        entry_bytes += len(chunk)
                        total_expanded += len(chunk)
                        if (
                            entry_bytes > MAX_DOCX_ENTRY_BYTES
                            or total_expanded > MAX_DOCX_EXPANDED_BYTES
                        ):
                            raise ValueError(
                                "DOCX archive exceeds safe extraction limits."
                            )
                        if inspect_xml:
                            window = (prev_tail + chunk).lower()
                            if b"<!doctype" in window or b"<!entity" in window:
                                raise ValueError(
                                    "XML DTD and entity declarations are forbidden in DOCX files."
                                )
                            prev_tail = window[-32:]
                if entry_bytes != info.file_size:
                    raise ValueError("DOCX archive contains inconsistent entry sizes.")
            required = {"[Content_Types].xml", "_rels/.rels", "word/document.xml"}
            if not required.issubset(seen_names):
                raise ValueError("Uploaded archive is not a valid DOCX package.")
    except zipfile.BadZipFile as error:
        raise ValueError("Malformed DOCX archive.") from error


def _extract_docx_text(content: bytes) -> str:
    _validate_docx_archive(content)
    doc = DocxDocument(io.BytesIO(content))
    blocks: list[str] = []
    total_chars = 0

    def append_block(value: str) -> None:
        nonlocal total_chars
        total_chars += len(value) + (1 if blocks else 0)
        if total_chars > MAX_EXTRACTED_CHARS:
            raise ValueError(
                f"Extracted document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
            )
        blocks.append(value)

    for paragraph in doc.paragraphs:
        append_block(paragraph.text)

    def collect_tables(tables) -> None:
        for table in tables:
            for row in table.rows:
                seen_cells: set[int] = set()
                cells: list[str] = []
                for cell in row.cells:
                    tc_id = id(getattr(cell, "_tc", cell))
                    if tc_id in seen_cells:
                        continue
                    seen_cells.add(tc_id)
                    cell_text = (cell.text or "").strip()
                    if cell_text:
                        cells.append(cell_text)
                    nested = getattr(cell, "tables", None)
                    if nested:
                        collect_tables(nested)
                if cells:
                    append_block(" | ".join(cells))

    collect_tables(doc.tables)
    return "\n".join(blocks)


def _extract_csv_text(content: bytes) -> str:
    decoded = content.decode("utf-8-sig")
    if len(decoded) > MAX_EXTRACTED_CHARS:
        raise ValueError(
            f"Extracted document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
        )
    if not decoded.strip():
        raise ValueError("CSV document is empty.")

    sample = decoded[:8192]
    try:
        dialect = csv.Sniffer().sniff(sample, delimiters=",;\t|")
    except csv.Error:
        dialect = csv.excel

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

    records: list[str] = []
    total_chars = 0
    for row_number, row in enumerate(reader, start=1):
        if not any(value.strip() for value in row):
            continue
        if len(row) > len(headers):
            headers.extend(
                f"column_{index + 1}" for index in range(len(headers), len(row))
            )
        fields = [
            f"{headers[index]}: {value.strip()}"
            for index, value in enumerate(row)
            if value.strip()
        ]
        record = f"CSV row {row_number}\n" + "\n".join(fields)
        total_chars += len(record) + (2 if records else 0)
        if total_chars > MAX_EXTRACTED_CHARS:
            raise ValueError(
                f"Extracted document text exceeds the {MAX_EXTRACTED_CHARS}-character limit."
            )
        records.append(record)

    if not records:
        raise ValueError("CSV document must contain at least one data row.")
    return "\n\n".join(records)
