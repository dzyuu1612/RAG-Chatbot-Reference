// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { StudioDialogNode } from '../../api/blueAiApi';
import { DialogTranslationsEditor } from './DialogTranslationsEditor';

const node: StudioDialogNode = {
  name: 'Welcome', type: 'WELCOME', matchIntent: '', matchEntityName: '', matchEntityValue: '',
  requiredEntityName: 'device', responseText: 'Xin chào', missingEntityPrompt: 'Thiết bị nào?', priority: 1,
  englishResponseText: 'Hello', englishMissingEntityPrompt: 'Your device?', englishIrrelevantResponseText: 'Please repeat',
};
let root: Root;
let host: HTMLDivElement;
let current: StudioDialogNode;
const onChange = vi.fn<(patch: Partial<StudioDialogNode>) => void>();
const renderEditor = async () => {
  await act(async () => root.render(<DialogTranslationsEditor node={current} onChange={onChange} inputClass="shared-input" labelClass="shared-label" />));
  host.querySelector('details')!.open = true;
};
const selectLocale = async (locale: string) => {
  const select = host.querySelector('select')!;
  await act(async () => {
    select.value = locale;
    select.dispatchEvent(new Event('change', { bubbles: true }));
  });
};
const editText = async (textarea: HTMLTextAreaElement, value: string) => {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!.call(textarea, value);
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
  });
  await renderEditor();
};

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  host = document.createElement('div');
  document.body.append(host);
  root = createRoot(host);
  current = structuredClone(node);
  onChange.mockReset().mockImplementation(patch => { current = { ...current, ...patch }; });
});
afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.unstubAllGlobals();
});

describe('Dialog translation language selection', () => {
  it.each([
    [0, 'responseText', '안녕하세요 {{location}}'],
    [1, 'missingEntityPrompt', '휴대전화 모델을 알려 주세요.'],
    [2, 'irrelevantResponseText', '다시 말씀해 주시겠어요?'],
  ] as const)('edits and clears Korean field %i without dropping any saved language', async (index, field, text) => {
    const translations = {
      en: { responseText: 'Hello', missingEntityPrompt: 'Device?', irrelevantResponseText: 'Please repeat' },
      'zh-CN': { responseText: '你好' },
      'ko-KR': { responseText: '안녕하세요', missingEntityPrompt: '기기는요?', irrelevantResponseText: '다시요?' },
      ja: { responseText: 'こんにちは' },
    };
    current = { ...node, translations: structuredClone(translations) };
    await renderEditor();
    await selectLocale('ko-KR');
    expect(host.querySelector('select')!.selectedOptions[0].textContent).toBe('Tiếng Hàn');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(host.querySelectorAll('textarea')[index], text);
    expect(current.translations).toEqual({ ...translations, 'ko-KR': { ...translations['ko-KR'], [field]: text } });
    await editText(host.querySelectorAll('textarea')[index], '');
    expect(current.translations).toEqual({ ...translations, 'ko-KR': { ...translations['ko-KR'], [field]: '' } });
    expect(current.englishResponseText).toBe('Hello');
  });
  it('offers Simplified Chinese on a legacy draft and labels all three reply fields', async () => {
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(select.labels?.[0].textContent).toContain('Ngôn ngữ bản dịch');
    expect(Array.from(select.options, option => [option.value, option.textContent])).toEqual([
      ['en', 'Tiếng Anh'], ['zh-CN', 'Tiếng Trung giản thể'], ['zh-TW', 'Tiếng Trung phồn thể'], ['ko-KR', 'Tiếng Hàn'], ['ja-JP', 'Tiếng Nhật'], ['fr-FR', 'Tiếng Pháp'], ['es-ES', 'Tiếng Tây Ban Nha'], ['ru-RU', 'Tiếng Nga'], ['th-TH', 'Tiếng Thái'], ['pt-PT', 'Tiếng Bồ Đào Nha'], ['de-DE', 'Tiếng Đức'], ['it-IT', 'Tiếng Ý'], ['hi-IN', 'Tiếng Hindi'], ['lo-LA', 'Tiếng Lào'], ['km-KH', 'Tiếng Khmer'], ['ar-SA', 'Tiếng Ả Rập'],
    ]);
    expect(select.value).toBe('en');
    await selectLocale('zh-CN');
    expect(select.value).toBe('zh-CN');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Trung giản thể',
      'Câu hỏi bổ sung — Tiếng Trung giản thể',
      'Lời đáp khi chưa rõ — Tiếng Trung giản thể',
    ]);
    expect(fields.every(field => field.value === '')).toBe(true);
    expect(host.textContent).toContain('{{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    expect(onChange).not.toHaveBeenCalled();
  });

  it('shows one French option and edits a legacy French draft under fr-FR', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        fr: { responseText: 'Bonjour {{location}}', missingEntityPrompt: 'Quel appareil utilisez-vous ?' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value.startsWith('fr'))
      .map(option => [option.value, option.textContent])).toEqual([['fr-FR', 'Tiếng Pháp']]);
    await selectLocale('fr-FR');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Pháp',
      'Câu hỏi bổ sung — Tiếng Pháp',
      'Lời đáp khi chưa rõ — Tiếng Pháp',
    ]);
    expect(fields[0].value).toBe('Bonjour {{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], 'Bienvenue {{location}}');
    expect(current.translations?.['fr-FR']).toEqual({
      responseText: 'Bienvenue {{location}}', missingEntityPrompt: 'Quel appareil utilisez-vous ?',
    });
    expect(current.translations?.fr).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it('shows one Russian option and keeps Dialog variables when editing', async () => {
    current = { ...node, translations: { ru: { responseText: 'Пакеты для {{location}}', missingEntityPrompt: 'На сколько дней?' } } };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value.startsWith('ru'))
      .map(option => [option.value, option.textContent])).toEqual([['ru-RU', 'Tiếng Nga']]);
    await selectLocale('ru-RU');
    const textarea = host.querySelector('textarea')!;
    expect(textarea.value).toContain('{{location}}');
    expect(textarea.labels?.[0].textContent).toContain('Tiếng Nga');
    await editText(textarea, 'Пакет eSIM для {{location}}');
    expect(current.translations?.['ru-RU']).toEqual({
      responseText: 'Пакет eSIM для {{location}}', missingEntityPrompt: 'На сколько дней?',
    });
    expect(current.translations?.ru).toBeUndefined();
  });

  it('keeps existing locales selectable without duplicating Chinese or offering the Vietnamese source', async () => {
    current = { ...node, translations: { 'zh-CN': { responseText: '你好' }, ja: { responseText: 'こんにちは' }, vi: { responseText: 'Xin chào' } } };
    await renderEditor();
    expect(Array.from(host.querySelector('select')!.options, option => option.value)).toEqual(['en', 'zh-CN', 'zh-TW', 'ko-KR', 'ja-JP', 'fr-FR', 'es-ES', 'ru-RU', 'th-TH', 'pt-PT', 'de-DE', 'it-IT', 'hi-IN', 'lo-LA', 'km-KH', 'ar-SA']);
    await selectLocale('ja-JP');
    expect(host.querySelector('textarea')!.value).toBe('こんにちは');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await selectLocale('zh-CN');
    expect(host.querySelector('textarea')!.value).toBe('你好');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
  });

  it.each([
    [0, 'responseText', '欢迎来到 {{location}}'],
    [1, 'missingEntityPrompt', '请选择设备'],
    [2, 'irrelevantResponseText', '请再说一次'],
  ] as const)('edits and clears Chinese field %i while keeping English and other locales', async (index, field, text) => {
    const translations = {
      en: { responseText: 'Hello', missingEntityPrompt: 'Device?', irrelevantResponseText: 'Please repeat' },
      'zh-CN': { responseText: '你好', missingEntityPrompt: '什么设备？', irrelevantResponseText: '我没听懂' },
      ja: { responseText: 'こんにちは' },
      vi: { responseText: 'Xin chào' },
    };
    current = { ...node, translations: structuredClone(translations) };
    await renderEditor();
    await selectLocale('zh-CN');
    await editText(host.querySelectorAll('textarea')[index], text);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(current.translations).toEqual({ ...translations, 'zh-CN': { ...translations['zh-CN'], [field]: text } });
    expect(host.querySelectorAll('textarea')[index].value).toBe(text);
    await editText(host.querySelectorAll('textarea')[index], '');
    expect(onChange).toHaveBeenCalledTimes(2);
    expect(current.translations).toEqual({ ...translations, 'zh-CN': { ...translations['zh-CN'], [field]: '' } });
    expect(host.querySelectorAll('textarea')[index].value).toBe('');
    expect(current.englishResponseText).toBe(node.englishResponseText);
    expect(current.englishMissingEntityPrompt).toBe(node.englishMissingEntityPrompt);
    expect(current.englishIrrelevantResponseText).toBe(node.englishIrrelevantResponseText);
    await selectLocale('en');
    expect(host.querySelector('textarea')!.value).toBe('Hello');
    await selectLocale('ja-JP');
    expect(host.querySelector('textarea')!.value).toBe('こんにちは');
    expect(translations['zh-CN'][field]).not.toBe('');
  });

  it.each([
    [0, 'responseText', 'こんにちは {{location}}。データを確認してください。'],
    [1, 'missingEntityPrompt', 'お使いの端末を教えてください。'],
    [2, 'irrelevantResponseText', 'もう一度教えてください。'],
  ] as const)('edits Japanese field %i, migrates the legacy alias, and keeps other translations', async (index, field, text) => {
    const translations = { en: { responseText: 'Hello' }, ja: { responseText: 'こんにちは' }, 'zh-CN': { responseText: '你好' } };
    current = { ...node, translations: structuredClone(translations) };
    await renderEditor();
    await selectLocale('ja-JP');
    expect(host.textContent).toContain('Nội dung trả lời — Tiếng Nhật');
    await editText(host.querySelectorAll('textarea')[index], text);
    expect(current.translations?.['ja-JP']?.[field]).toBe(text);
    expect(current.translations?.ja).toBeUndefined();
    expect(current.translations?.['zh-CN']).toEqual(translations['zh-CN']);
    await editText(host.querySelectorAll('textarea')[index], '');
    expect(current.translations?.['ja-JP']?.[field]).toBe('');
    expect(host.querySelectorAll('textarea')[index].value).toBe('');
  });

  it('shows one Thai option, hides legacy th, updates helper text, and migrates on edit', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        th: { responseText: 'สวัสดี {{location}}', missingEntityPrompt: 'รุ่นไหนคะ?' },
        'nl-NL': { responseText: 'Hallo' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'th' || option.value === 'th-TH')
      .map(option => [option.value, option.textContent])).toEqual([['th-TH', 'Tiếng Thái']]);

    await selectLocale('nl-NL');
    expect(host.textContent).toContain('tiếng Trung phồn thể');
    expect(host.textContent).toContain('tiếng Pháp, tiếng Tây Ban Nha, tiếng Nga, tiếng Thái, tiếng Bồ Đào Nha, tiếng Đức, tiếng Ý, tiếng Hindi, tiếng Lào, tiếng Khmer và tiếng Ả Rập');

    await selectLocale('th-TH');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields[0].labels?.[0].textContent).toContain('Tiếng Thái');
    expect(fields[0].value).toBe('สวัสดี {{location}}');
    await editText(fields[0], 'ยินดีต้อนรับสู่ {{location}}');
    expect(current.translations?.['th-TH']).toEqual({
      responseText: 'ยินดีต้อนรับสู่ {{location}}',
      missingEntityPrompt: 'รุ่นไหนคะ?',
    });
    expect(current.translations?.th).toBeUndefined();
  });

  it('adds Chinese to a legacy draft without losing its English text or prompts', async () => {
    await renderEditor();
    await selectLocale('zh-CN');
    await editText(host.querySelector('textarea')!, '你好 {{location}}');
    expect(current.translations?.['zh-CN'].responseText).toBe('你好 {{location}}');
    await selectLocale('en');
    expect(Array.from(host.querySelectorAll('textarea'), field => field.value)).toEqual(['Hello', 'Your device?', 'Please repeat']);
    expect(current.englishResponseText).toBe('Hello');
    expect(current.englishMissingEntityPrompt).toBe('Your device?');
    expect(current.englishIrrelevantResponseText).toBe('Please repeat');
  });

  it('shows one Traditional Chinese option, hides legacy zh-HK, migrates on edit, and preserves other locales', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'zh-CN': { responseText: '你好' },
        'zh-HK': { responseText: '您好 {{location}}', missingEntityPrompt: '請問您使用哪款裝置？', irrelevantResponseText: '請再說一次' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'zh-TW' || option.value === 'zh-HK')
      .map(option => [option.value, option.textContent])).toEqual([['zh-TW', 'Tiếng Trung phồn thể']]);

    await selectLocale('zh-TW');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Trung phồn thể',
      'Câu hỏi bổ sung — Tiếng Trung phồn thể',
      'Lời đáp khi chưa rõ — Tiếng Trung phồn thể',
    ]);
    expect(fields.map(field => field.value)).toEqual([
      '您好 {{location}}',
      '請問您使用哪款裝置？',
      '請再說一次',
    ]);

    await editText(fields[0], '歡迎使用 {{location}} eSIM');
    expect(current.translations?.['zh-TW']).toEqual({
      responseText: '歡迎使用 {{location}} eSIM',
      missingEntityPrompt: '請問您使用哪款裝置？',
      irrelevantResponseText: '請再說一次',
    });
    expect(current.translations?.['zh-HK']).toBeUndefined();
    expect(current.translations?.['zh-CN']).toEqual({ responseText: '你好' });
    expect(current.translations?.en).toEqual({ responseText: 'Hello' });

    await editText(host.querySelectorAll('textarea')[1], '');
    expect(current.translations?.['zh-TW']?.missingEntityPrompt).toBe('');
    expect(host.querySelectorAll('textarea')[1].value).toBe('');
  });

  it('shows one Spanish option, hides legacy es, and migrates on edit', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        es: { responseText: 'Hola {{location}}', missingEntityPrompt: '¿Qué dispositivo usas?' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'es' || option.value === 'es-ES')
      .map(option => [option.value, option.textContent])).toEqual([['es-ES', 'Tiếng Tây Ban Nha']]);
    await selectLocale('es-ES');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Tây Ban Nha',
      'Câu hỏi bổ sung — Tiếng Tây Ban Nha',
      'Lời đáp khi chưa rõ — Tiếng Tây Ban Nha',
    ]);
    expect(fields[0].value).toBe('Hola {{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], 'Bienvenido a {{location}}');
    expect(current.translations?.['es-ES']).toEqual({
      responseText: 'Bienvenido a {{location}}',
      missingEntityPrompt: '¿Qué dispositivo usas?',
    });
    expect(current.translations?.es).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it('shows one Portuguese option, hides legacy pt and pt-BR, and migrates both on edit', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        pt: { responseText: 'Olá {{location}}', missingEntityPrompt: 'Que dispositivo utiliza?' },
        'pt-BR': { responseText: 'Oi {{location}}' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value.startsWith('pt'))
      .map(option => [option.value, option.textContent])).toEqual([['pt-PT', 'Tiếng Bồ Đào Nha']]);
    await selectLocale('pt-PT');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Bồ Đào Nha',
      'Câu hỏi bổ sung — Tiếng Bồ Đào Nha',
      'Lời đáp khi chưa rõ — Tiếng Bồ Đào Nha',
    ]);
    expect(fields[0].value).toBe('Olá {{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], 'Bem-vindo a {{location}}');
    expect(current.translations?.['pt-PT']).toEqual({
      responseText: 'Bem-vindo a {{location}}',
      missingEntityPrompt: 'Que dispositivo utiliza?',
    });
    expect(current.translations?.pt).toBeUndefined();
    expect(current.translations?.['pt-BR']).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it('migrates legacy pt-BR to pt-PT when pt is absent', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'pt-BR': { responseText: 'Olá de {{location}}', missingEntityPrompt: 'Qual aparelho?' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value.startsWith('pt'))
      .map(option => [option.value, option.textContent])).toEqual([['pt-PT', 'Tiếng Bồ Đào Nha']]);
    await selectLocale('pt-PT');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields[0].value).toBe('Olá de {{location}}');
    await editText(fields[0], 'Olá {{location}}');
    expect(current.translations?.['pt-PT']).toEqual({
      responseText: 'Olá {{location}}',
      missingEntityPrompt: 'Qual aparelho?',
    });
    expect(current.translations?.['pt-BR']).toBeUndefined();
  });

  it('shows one German option, hides legacy de, de-AT, and de-CH, migrates all three on edit, and preserves other locales', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'fr-FR': { responseText: 'Bonjour' },
        de: { responseText: 'Hallo {{location}}', missingEntityPrompt: 'Welches Gerät nutzen Sie?' },
        'de-AT': { responseText: 'Servus {{location}}' },
        'de-CH': { responseText: 'Grüezi {{location}}' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'de' || option.value.startsWith('de-'))
      .map(option => [option.value, option.textContent])).toEqual([['de-DE', 'Tiếng Đức']]);
    await selectLocale('de-DE');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Đức',
      'Câu hỏi bổ sung — Tiếng Đức',
      'Lời đáp khi chưa rõ — Tiếng Đức',
    ]);
    expect(fields[0].value).toBe('Hallo {{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], 'Willkommen in {{location}}');
    expect(current.translations?.['de-DE']).toEqual({
      responseText: 'Willkommen in {{location}}',
      missingEntityPrompt: 'Welches Gerät nutzen Sie?',
    });
    expect(current.translations?.de).toBeUndefined();
    expect(current.translations?.['de-AT']).toBeUndefined();
    expect(current.translations?.['de-CH']).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
    expect(current.translations?.['fr-FR']).toEqual({ responseText: 'Bonjour' });
  });

  it.each([
    ['de-AT', 'Servus {{location}}', 'Welches Gerät nutzen Sie?'],
    ['de-CH', 'Grüezi {{location}}', 'Welches Gerät nutzen Sie?'],
  ] as const)('migrates legacy %s to de-DE when de is absent', async (legacyCode, initialText, promptText) => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        [legacyCode]: { responseText: initialText, missingEntityPrompt: promptText },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'de' || option.value.startsWith('de-'))
      .map(option => [option.value, option.textContent])).toEqual([['de-DE', 'Tiếng Đức']]);
    await selectLocale('de-DE');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields[0].value).toBe(initialText);
    await editText(fields[0], 'Hallo {{location}}');
    expect(current.translations?.['de-DE']).toEqual({
      responseText: 'Hallo {{location}}',
      missingEntityPrompt: promptText,
    });
    expect(current.translations?.[legacyCode]).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it('shows one Italian option, hides legacy it and it-CH, migrates both on edit, and preserves other locales', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'fr-FR': { responseText: 'Bonjour' },
        it: { responseText: 'Ciao {{location}}', missingEntityPrompt: 'Quale dispositivo utilizza?' },
        'it-CH': { responseText: 'Salve {{location}}' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'it' || option.value.startsWith('it-'))
      .map(option => [option.value, option.textContent])).toEqual([['it-IT', 'Tiếng Ý']]);
    await selectLocale('it-IT');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Ý',
      'Câu hỏi bổ sung — Tiếng Ý',
      'Lời đáp khi chưa rõ — Tiếng Ý',
    ]);
    expect(fields[0].value).toBe('Ciao {{location}}');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], 'Benvenuto a {{location}}');
    expect(current.translations?.['it-IT']).toEqual({
      responseText: 'Benvenuto a {{location}}',
      missingEntityPrompt: 'Quale dispositivo utilizza?',
    });
    expect(current.translations?.it).toBeUndefined();
    expect(current.translations?.['it-CH']).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
    expect(current.translations?.['fr-FR']).toEqual({ responseText: 'Bonjour' });
  });

  it('migrates legacy it-CH to it-IT when it is absent', async () => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'it-CH': { responseText: 'Salve da {{location}}', missingEntityPrompt: 'Quale modello?' },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'it' || option.value.startsWith('it-'))
      .map(option => [option.value, option.textContent])).toEqual([['it-IT', 'Tiếng Ý']]);
    await selectLocale('it-IT');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields[0].value).toBe('Salve da {{location}}');
    await editText(fields[0], 'Benvenuto in {{location}}');
    expect(current.translations?.['it-IT']).toEqual({
      responseText: 'Benvenuto in {{location}}',
      missingEntityPrompt: 'Quale modello?',
    });
    expect(current.translations?.['it-CH']).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it.each([
    ['hi-IN', 'hi', 'Tiếng Hindi', 'नमस्ते {{location}}', 'कौन सा डिवाइस?', 'स्वागत है {{location}}'],
    ['lo-LA', 'lo', 'Tiếng Lào', 'ສະບາຍດີ {{location}}', 'ໃຊ້ອຸປະກອນໃດ?', 'ຍິນດີຕ້ອນຮັບສູ່ {{location}}'],
    ['km-KH', 'km', 'Tiếng Khmer', 'សួស្តី {{location}}', 'តើប្រើឧបករណ៍ណា?', 'សូមស្វាគមន៍មកកាន់ {{location}}'],
  ] as const)('shows one %s option, hides legacy %s, keeps LTR textareas, and migrates on edit', async (canonical, legacy, label, initialText, promptText, updatedText) => {
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        [legacy]: { responseText: initialText, missingEntityPrompt: promptText },
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    const prefix = canonical.slice(0, 2);
    expect(Array.from(select.options).filter(option => option.value === prefix || option.value === canonical)
      .map(option => [option.value, option.textContent])).toEqual([[canonical, label]]);
    await selectLocale(canonical);
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields).toHaveLength(3);
    expect(fields.every(field => field.getAttribute('dir') === 'ltr')).toBe(true);
    expect(fields[0].labels?.[0].textContent).toContain(label);
    expect(fields[0].value).toBe(initialText);
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');
    await editText(fields[0], updatedText);
    expect(current.translations?.[canonical]).toEqual({
      responseText: updatedText,
      missingEntityPrompt: promptText,
    });
    expect(current.translations?.[legacy]).toBeUndefined();
    expect(current.translations?.en.responseText).toBe('Hello');
  });

  it('shows one Arabic option, hides all 14 legacy aliases, sets explicit dir="rtl" on all 3 textareas, and migrates on edit', async () => {
    const aliases = ['ar', 'ar-AE', 'ar-EG', 'ar-QA', 'ar-KW', 'ar-MA', 'ar-BH', 'ar-OM', 'ar-JO', 'ar-LB', 'ar-IQ', 'ar-TN', 'ar-DZ', 'ar-001'] as const;
    current = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'fr-FR': { responseText: 'Bonjour' },
        ...Object.fromEntries(aliases.map(alias => [alias, {
          responseText: `{{selected_plan_name}} (${alias})`,
          missingEntityPrompt: `{{location}}؟ (${alias})`,
        }])),
      },
    };
    await renderEditor();
    const select = host.querySelector('select')!;
    expect(Array.from(select.options).filter(option => option.value === 'ar' || option.value.startsWith('ar-'))
      .map(option => [option.value, option.textContent])).toEqual([['ar-SA', 'Tiếng Ả Rập']]);

    await selectLocale('ar-SA');
    const fields = Array.from(host.querySelectorAll('textarea'));
    expect(fields).toHaveLength(3);
    expect(fields.map(field => field.labels?.[0].querySelector('span')?.textContent)).toEqual([
      'Nội dung trả lời — Tiếng Ả Rập',
      'Câu hỏi bổ sung — Tiếng Ả Rập',
      'Lời đáp khi chưa rõ — Tiếng Ả Rập',
    ]);
    // Must stay explicit RTL even when template begins with LTR placeholder {{selected_plan_name}}.
    expect(fields.every(field => field.getAttribute('dir') === 'rtl')).toBe(true);
    expect(fields[0].value).toBe('{{selected_plan_name}} (ar)');
    expect(host.textContent).not.toContain('Bản dịch này được lưu để mở rộng');

    await editText(fields[0], '{{selected_plan_name}} مناسب للسفر في {{location}}');
    expect(current.translations?.['ar-SA']).toEqual({
      responseText: '{{selected_plan_name}} مناسب للسفر في {{location}}',
      missingEntityPrompt: '{{location}}؟ (ar)',
    });
    for (const alias of aliases) {
      expect(current.translations?.[alias]).toBeUndefined();
    }
    expect(current.translations?.['fr-FR']).toEqual({ responseText: 'Bonjour' });

    await selectLocale('en');
    expect(Array.from(host.querySelectorAll('textarea')).every(field => field.getAttribute('dir') === 'ltr')).toBe(true);
  });
});
