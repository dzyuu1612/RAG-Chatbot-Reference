import React from 'react';

const RTL_SCRIPT_PATTERN = /[\u0590-\u08FF\uFB1D-\uFDFF\uFE70-\uFEFF]/;

const CURRENCY_CODES =
  'VND|USD|EUR|GBP|CHF|JPY|KRW|CNY|TWD|HKD|THB|RUB|BRL|MXN|INR|LAK|KHR|SAR|AED|QAR|KWD|EGP|MAD';
const DATA_UNITS = 'KB|MB|GB|TB|Mbps|kbps';
const DIGIT = '[0-9\\u0660-\\u0669\\u06F0-\\u06F9]';

const LTR_ISLAND_PATTERNS = [
  // 1. URLs (highest priority so SKUs/acronyms inside URLs stay in one island)
  String.raw`https?:\/\/[^\s<>'"،؛؟]+`,
  // 2. Full SKUs (including internal space before -7D) and SM-DP+ / hyphenated uppercase product codes
  String.raw`BLU-ESIM-[A-Za-z0-9 ._-]{1,140}?-[A-Fa-f0-9]{8}`,
  String.raw`(?<![A-Za-z0-9_])SM-DP\+(?![A-Za-z0-9_])`,
  String.raw`[A-Z]{2,}(?:-[A-Z0-9]{2,})+`,
  // 3. USSD / MMI shortcodes (e.g. *#06#, *101#)
  String.raw`(?=[*#0-9]*[0-9])[*#][0-9*#]{2,}`,
  // 4. Currency prices (suffix ISO code or prefix currency symbol)
  String.raw`${DIGIT}+(?:[.,\u066B\u066C]${DIGIT}+)*\s*(?:${CURRENCY_CODES})\b`,
  String.raw`\$[0-9]+(?:[.,][0-9]+)*`,
  // 5. Data / speed values and ranges (e.g. 500MB-1.5GB, 10-20 GB, 100 Mbps)
  String.raw`\d+(?:[.,]\d+)?(?:\s*[-–]\s*\d+(?:[.,]\d+)?)*\s*(?:${DATA_UNITS})\b(?:\s*[-–]\s*\d+(?:[.,]\d+)?(?:\s*(?:${DATA_UNITS})\b)?|\s*\/\s*\d+(?:[.,]\d+)?\s*(?:${DATA_UNITS})\b)*`,
  // 6. English UI breadcrumb paths & standalone technical acronyms
  String.raw`[A-Z][A-Za-z0-9]*(?: [A-Za-z0-9]+)*(?:\s*>\s*[A-Z][A-Za-z0-9]*(?: [A-Za-z0-9]+)*)+`,
  String.raw`\b(?:eSIM|SIM|APN|EID|ICCID|QR|iOS|Android|iPhone|LTE|4G|5G)\b`,
];

const LTR_ISLAND_SOURCE = LTR_ISLAND_PATTERNS.join('|');

/**
 * Returns true if the text contains any RTL script codepoints
 * (Hebrew, Arabic, Syriac, Thaana, NKo, or Arabic Presentation Forms).
 */
export function hasRtlScript(text: string): boolean {
  return Boolean(text) && RTL_SCRIPT_PATTERN.test(text);
}

/**
 * Isolates embedded LTR technical islands inside RTL text using `<bdi dir="ltr">`
 * without inserting invisible Unicode BiDi control characters, preserving pure clipboard copy.
 * Returns `text` directly as a plain string when no RTL context is present.
 */
export function renderPlainTextWithLtrIslands(
  text: string,
  inRtlContext = hasRtlScript(text),
): React.ReactNode {
  if (!text || !inRtlContext) {
    return text;
  }

  const matcher = new RegExp(LTR_ISLAND_SOURCE, 'g');
  const nodes: React.ReactNode[] = [];
  let lastIndex = 0;
  let match: RegExpExecArray | null;
  let keyIndex = 0;

  while ((match = matcher.exec(text)) !== null) {
    if (match.index > lastIndex) {
      nodes.push(text.slice(lastIndex, match.index));
    }
    nodes.push(
      <bdi key={`ltr-${keyIndex++}`} dir="ltr" className="bidi-isolate-ltr">
        {match[0]}
      </bdi>,
    );
    lastIndex = match.index + match[0].length;
  }

  if (lastIndex === 0) {
    return text;
  }

  if (lastIndex < text.length) {
    nodes.push(text.slice(lastIndex));
  }

  return nodes;
}
