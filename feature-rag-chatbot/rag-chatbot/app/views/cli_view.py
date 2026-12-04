"""CLI terminal rendering and interactive prompt formatting."""

import sys


def configure_terminal_utf8() -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")


def render_document_count(count: int) -> None:
    print("Số document đọc được:", count)


def prompt_question(prompt_label: str = "Question: ") -> str:
    return input(prompt_label)


def render_answer(answer: str) -> None:
    print(answer)
