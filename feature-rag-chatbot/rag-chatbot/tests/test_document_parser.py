import io
import unittest

from docx import Document as DocxDocument
from pypdf import PdfWriter

from app.repositories.faiss_repository import _build_user_chunks
from app.services.document_parser import ParsedSegment, extract_segments


def _build_two_page_pdf(page1_text: str, page2_text: str) -> bytes:
    """Build a minimal valid 2-page PDF in memory using Helvetica Type1 font."""
    stream1 = f"BT /F1 12 Tf 50 250 Td ({page1_text}) Tj ET".encode("latin-1")
    stream2 = f"BT /F1 12 Tf 50 250 Td ({page2_text}) Tj ET".encode("latin-1")
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
        (
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] "
            b"/Resources << /Font << /F1 5 0 R >> >> /Contents 6 0 R >>"
        ),
        (
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] "
            b"/Resources << /Font << /F1 5 0 R >> >> /Contents 7 0 R >>"
        ),
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        b"<< /Length %d >>\nstream\n%s\nendstream" % (len(stream1), stream1),
        b"<< /Length %d >>\nstream\n%s\nendstream" % (len(stream2), stream2),
    ]
    pdf = io.BytesIO(b"%PDF-1.4\n")
    pdf.seek(0, io.SEEK_END)
    offsets = [0]
    for number, value in enumerate(objects, start=1):
        offsets.append(pdf.tell())
        pdf.write(b"%d 0 obj\n%s\nendobj\n" % (number, value))
    xref_offset = pdf.tell()
    pdf.write(b"xref\n0 %d\n0000000000 65535 f \n" % (len(objects) + 1))
    for offset in offsets[1:]:
        pdf.write(b"%010d 00000 n \n" % offset)
    pdf.write(
        b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n"
        % (len(objects) + 1, xref_offset)
    )
    return pdf.getvalue()


class DocumentParserAndChunkingTests(unittest.TestCase):
    def test_csv_medium_rows_stay_intact_without_split_or_overlap_bleed(self):
        rows = []
        for idx in range(1, 4):
            body = (
                f"ROW{idx}_START_TOKEN "
                + (f"Quy định hành lý số {idx} áp dụng cho khách du lịch. " * 22)
                + f"ROW{idx}_END_TOKEN"
            )
            rows.append(f'SKU{idx},Nhật Bản,"{body}"')
        csv_bytes = ("sku,country_vi,details\n" + "\n".join(rows) + "\n").encode("utf-8")

        segments = extract_segments(csv_bytes, "text/csv", "rules.csv")
        self.assertEqual(3, len(segments))
        for seg in segments:
            self.assertTrue(seg.preserve_whole)
            self.assertGreaterEqual(len(seg.text), 1150)
            self.assertLessEqual(len(seg.text), 1500)

        chunks = _build_user_chunks(
            document_id="doc-csv-1",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="rules.csv",
            text="",
            chunk_size=1000,
            chunk_overlap=150,
            segments=segments,
        )

        self.assertEqual(3, len(chunks))
        for idx, chunk in enumerate(chunks, start=1):
            self.assertEqual(idx, chunk.metadata["csv_row"])
            self.assertIn(f"ROW{idx}_START_TOKEN", chunk.page_content)
            self.assertIn(f"ROW{idx}_END_TOKEN", chunk.page_content)
            for other_idx in (1, 2, 3):
                if other_idx != idx:
                    self.assertNotIn(f"ROW{other_idx}_START_TOKEN", chunk.page_content)
                    self.assertNotIn(f"ROW{other_idx}_END_TOKEN", chunk.page_content)

    def test_csv_short_rows_across_countries_never_merge(self):
        jp_note = (
            "JP_UNIQUE_MARKER: Mang tối đa 10000 JPY tiền mặt và khai báo đầy đủ khi nhập cảnh tại sân bay quốc tế."
        )
        kr_note = (
            "KR_UNIQUE_MARKER: Không mang thực phẩm tươi sống hoặc trái cây chưa kiểm dịch khi nhập cảnh Hàn Quốc."
        )
        csv_bytes = (
            "country_vi,country_en,title,note\n"
            f'Nhật Bản,Japan,Tiền tệ,"{jp_note}"\n'
            f'Hàn Quốc,South Korea,Thực phẩm,"{kr_note}"\n'
        ).encode("utf-8")

        segments = extract_segments(csv_bytes, "text/csv", "short_countries.csv")
        self.assertEqual(2, len(segments))
        for seg in segments:
            self.assertLess(len(seg.text), 260)
            self.assertGreaterEqual(len(seg.text), 150)

        chunks = _build_user_chunks(
            document_id="doc-csv-2",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="short_countries.csv",
            text="",
            chunk_size=1000,
            chunk_overlap=150,
            segments=segments,
        )

        self.assertEqual(2, len(chunks))
        self.assertEqual(1, chunks[0].metadata["csv_row"])
        self.assertIn("JP_UNIQUE_MARKER", chunks[0].page_content)
        self.assertNotIn("KR_UNIQUE_MARKER", chunks[0].page_content)

        self.assertEqual(2, chunks[1].metadata["csv_row"])
        self.assertIn("KR_UNIQUE_MARKER", chunks[1].page_content)
        self.assertNotIn("JP_UNIQUE_MARKER", chunks[1].page_content)

    def test_csv_oversized_row_splits_internally_with_context_prefix_on_continuations(self):
        sentence = "Du khách cần kiểm tra thời hạn hộ chiếu trước khi khởi hành. "
        long_detail = ("OVERSIZED_START " + (sentence * 52) + "OVERSIZED_END").strip()
        csv_bytes = (
            "country_vi,country_en,title,details\n"
            f'Nhật Bản,Japan,Quy định xuất nhập cảnh,"{long_detail}"\n'
            'Singapore,Singapore,Ngắn,"SHORT_ROW_MARKER"\n'
        ).encode("utf-8")

        segments = extract_segments(csv_bytes, "text/csv", "oversized.csv")
        self.assertEqual(2, len(segments))
        self.assertGreater(len(segments[0].text), 3000)
        expected_prefix = "country_vi: Nhật Bản | country_en: Japan | title: Quy định xuất nhập cảnh"
        self.assertEqual(expected_prefix, segments[0].context_prefix)

        chunks = _build_user_chunks(
            document_id="doc-csv-3",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="oversized.csv",
            text="",
            chunk_size=1000,
            chunk_overlap=150,
            segments=segments,
        )

        row1_chunks = [c for c in chunks if c.metadata.get("csv_row") == 1]
        row2_chunks = [c for c in chunks if c.metadata.get("csv_row") == 2]
        self.assertGreaterEqual(len(row1_chunks), 3)
        self.assertEqual(1, len(row2_chunks))

        self.assertTrue(row1_chunks[0].page_content.startswith("CSV row 1"))
        self.assertTrue(any("OVERSIZED_START" in c.page_content for c in row1_chunks))
        self.assertNotIn("SHORT_ROW_MARKER", row1_chunks[0].page_content)
        for continuation in row1_chunks[1:]:
            self.assertTrue(
                continuation.page_content.startswith(f"[{expected_prefix}]\n")
            )
            self.assertNotIn("SHORT_ROW_MARKER", continuation.page_content)
        self.assertIn("OVERSIZED_END", row1_chunks[-1].page_content)
        self.assertIn("SHORT_ROW_MARKER", row2_chunks[0].page_content)
        self.assertNotIn("OVERSIZED_START", row2_chunks[0].page_content)

    def test_csv_semicolons_inside_quoted_vietnamese_text_still_uses_comma_delimiter(self):
        csv_text = (
            "sku,country_vi,note\n"
            'VN01,Việt Nam,"Lưu ý 1: mang hộ chiếu; kiểm tra visa; giữ vé máy bay; không mang pin sạc ký gửi"\n'
            'TH01,Thái Lan,"Lưu ý 2: khai báo TDAC; mang tiền mặt; tôn trọng hoàng gia; mặc trang phục kín đáo"\n'
        )
        segments = extract_segments(csv_text.encode("utf-8"), "text/csv", "semicolons.csv")

        self.assertEqual(2, len(segments))
        self.assertIn("sku: VN01", segments[0].text)
        self.assertIn("country_vi: Việt Nam", segments[0].text)
        self.assertIn(
            "note: Lưu ý 1: mang hộ chiếu; kiểm tra visa; giữ vé máy bay; không mang pin sạc ký gửi",
            segments[0].text,
        )
        self.assertIn("sku: TH01", segments[1].text)
        self.assertIn("country_vi: Thái Lan", segments[1].text)

    def test_docx_headings_long_body_and_merged_table_rows(self):
        doc = DocxDocument()
        doc.add_heading("Quy định chung", level=1)
        long_body = " ".join(
            f"Đoạn quy định số {i:03d} hướng dẫn thủ tục nhập cảnh và kiểm tra hành lý tại cửa khẩu quốc tế."
            for i in range(1, 22)
        )
        self.assertGreater(len(long_body), 1700)
        doc.add_paragraph(long_body)

        table = doc.add_table(rows=3, cols=3)
        headers = ["Quốc gia", "Hạn mức", "Ghi chú"]
        for col_idx, header in enumerate(headers):
            table.cell(0, col_idx).text = header

        table.cell(1, 0).text = "Nhật Bản"
        table.cell(1, 1).text = "10000 JPY"
        table.cell(1, 2).text = "Khai báo khi vượt mức"

        # Merge first two cells horizontally on row 2
        merged = table.cell(2, 0).merge(table.cell(2, 1))
        merged.text = "MERGED_KOREA_CELL"
        table.cell(2, 2).text = "Áp dụng toàn quốc"

        doc.add_heading("Lưu ý bổ sung", level=2)
        doc.add_paragraph("Luôn giữ bản sao hộ chiếu khi di chuyển.")

        buf = io.BytesIO()
        doc.save(buf)

        segments = extract_segments(
            buf.getvalue(),
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "guide.docx",
        )

        # Order: Heading 1 prose -> Table row 1 -> Table row 2 -> Heading 2 prose
        self.assertEqual(4, len(segments))
        self.assertEqual({"section": "Quy định chung"}, segments[0].metadata)
        self.assertEqual("Quy định chung", segments[0].context_prefix)
        self.assertFalse(segments[0].preserve_whole)

        self.assertTrue(segments[1].preserve_whole)
        self.assertEqual({"table_row": 1, "section": "Quy định chung"}, segments[1].metadata)
        self.assertIn("Quốc gia: Nhật Bản", segments[1].text)
        self.assertIn("Hạn mức: 10000 JPY", segments[1].text)

        self.assertTrue(segments[2].preserve_whole)
        self.assertEqual({"table_row": 2, "section": "Quy định chung"}, segments[2].metadata)
        self.assertEqual(1, segments[2].text.count("MERGED_KOREA_CELL"))
        self.assertIn("Áp dụng toàn quốc", segments[2].text)

        self.assertEqual({"section": "Quy định chung > Lưu ý bổ sung"}, segments[3].metadata)
        self.assertEqual("Quy định chung > Lưu ý bổ sung", segments[3].context_prefix)

        chunks = _build_user_chunks(
            document_id="doc-docx-1",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="guide.docx",
            text="",
            chunk_size=1000,
            chunk_overlap=150,
            segments=segments,
        )

        prose_h1_chunks = [
            c
            for c in chunks
            if c.metadata.get("section") == "Quy định chung"
            and "table_row" not in c.metadata
        ]
        self.assertGreaterEqual(len(prose_h1_chunks), 2)
        for continuation in prose_h1_chunks[1:]:
            self.assertTrue(continuation.page_content.startswith("[Quy định chung]\n"))

        table_row_1_chunks = [c for c in chunks if c.metadata.get("table_row") == 1]
        table_row_2_chunks = [c for c in chunks if c.metadata.get("table_row") == 2]
        self.assertEqual(1, len(table_row_1_chunks))
        self.assertEqual(1, len(table_row_2_chunks))
        self.assertNotIn("MERGED_KOREA_CELL", table_row_1_chunks[0].page_content)
        self.assertNotIn("Nhật Bản", table_row_2_chunks[0].page_content)

    def test_docx_empty_document_raises_value_error(self):
        doc = DocxDocument()
        doc.add_paragraph("   ")
        buf = io.BytesIO()
        doc.save(buf)

        with self.assertRaisesRegex(ValueError, "no extractable text"):
            extract_segments(
                buf.getvalue(),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "empty.docx",
            )

    def test_pdf_multipage_preserves_page_metadata_and_separates_pages(self):
        pdf_bytes = _build_two_page_pdf(
            "Page one Tokyo entry rules",
            "Page two Seoul customs rules",
        )

        segments = extract_segments(pdf_bytes, "application/pdf", "multipage.pdf")
        self.assertEqual(2, len(segments))
        self.assertEqual({"page": 1}, segments[0].metadata)
        self.assertEqual("Page 1", segments[0].context_prefix)
        self.assertIn("Page one Tokyo entry rules", segments[0].text)
        self.assertNotIn("Page two Seoul customs rules", segments[0].text)

        self.assertEqual({"page": 2}, segments[1].metadata)
        self.assertEqual("Page 2", segments[1].context_prefix)
        self.assertIn("Page two Seoul customs rules", segments[1].text)
        self.assertNotIn("Page one Tokyo entry rules", segments[1].text)

        chunks = _build_user_chunks(
            document_id="doc-pdf-1",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="multipage.pdf",
            text="",
            chunk_size=1000,
            chunk_overlap=150,
            segments=segments,
        )
        self.assertEqual(2, len(chunks))
        self.assertEqual(1, chunks[0].metadata["page"])
        self.assertEqual(2, chunks[1].metadata["page"])

    def test_pdf_blank_without_extractable_text_raises_value_error(self):
        writer = PdfWriter()
        writer.add_blank_page(width=300, height=300)
        buf = io.BytesIO()
        writer.write(buf)

        with self.assertRaisesRegex(ValueError, "no extractable text"):
            extract_segments(buf.getvalue(), "application/pdf", "scanned.pdf")

    def test_markdown_preserves_atx_heading_trail_and_ignores_fenced_code_hashes(self):
        long_sub_body = " ".join(
            f"Nội dung chi tiết mục con số {i:03d} giải thích quy trình kiểm tra chứng từ."
            for i in range(1, 25)
        )
        md_text = (
            "# Section\n"
            "Mở đầu mục chính.\n\n"
            "## Sub\n"
            "```python\n"
            "# Heading inside fenced code must be ignored\n"
            "## Subheading inside fenced code must also be ignored\n"
            "print('ok')\n"
            "```\n"
            f"{long_sub_body}\n\n"
            "# Next Section\n"
            "Kết thúc tài liệu.\n"
        )

        segments = extract_segments(
            md_text.encode("utf-8"), "text/markdown", "handbook.md"
        )
        self.assertEqual(
            [
                "Section",
                "Section > Sub",
                "Next Section",
            ],
            [seg.metadata.get("section") for seg in segments],
        )
        self.assertEqual("Section > Sub", segments[1].context_prefix)
        self.assertIn("# Heading inside fenced code must be ignored", segments[1].text)

        chunks = _build_user_chunks(
            document_id="doc-md-1",
            owner_id="owner-1",
            source_type="USER_DOCUMENT",
            filename="handbook.md",
            text="",
            chunk_size=700,
            chunk_overlap=100,
            segments=segments,
        )

        sub_chunks = [c for c in chunks if c.metadata.get("section") == "Section > Sub"]
        self.assertGreaterEqual(len(sub_chunks), 2)
        for continuation in sub_chunks[1:]:
            self.assertTrue(continuation.page_content.startswith("[Section > Sub]\n"))

        # Confirm ParsedSegment type usage remains direct and consistent
        self.assertTrue(all(isinstance(seg, ParsedSegment) for seg in segments))


if __name__ == "__main__":
    unittest.main()
