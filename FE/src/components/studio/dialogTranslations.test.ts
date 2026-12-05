import { describe, expect, it } from 'vitest';
import type { StudioDialogNode } from '../../api/blueAiApi';
import { dialogReply, patchDialogReply } from './dialogTranslations';

const node: StudioDialogNode = {
  name: 'Welcome', type: 'WELCOME', matchIntent: '', matchEntityName: '', matchEntityValue: '',
  requiredEntityName: '', responseText: 'Xin chào', missingEntityPrompt: '', priority: 1,
  englishResponseText: 'Hello', englishMissingEntityPrompt: 'Your device?',
};

describe('Dialog language dictionaries', () => {
  it('reads old English fields only when the language dictionary was omitted', () => {
    expect(dialogReply(node, 'en').responseText).toBe('Hello');
    expect(dialogReply({ ...node, translations: {} }, 'en')).toEqual({});
  });
  it('preserves other languages and prompt fields when editing an English response', () => {
    const original = { ...node, translations: { en: { responseText: 'Hello', missingEntityPrompt: 'Device?' }, ja: { responseText: 'こんにちは' } } };
    const patch = patchDialogReply(original, 'en', { responseText: 'Welcome' });
    expect(patch.translations?.en).toEqual({ responseText: 'Welcome', missingEntityPrompt: 'Device?' });
    expect(patch.translations?.ja.responseText).toBe('こんにちは');
    expect(original.translations.en.responseText).toBe('Hello');
    expect(patch.englishResponseText).toBe('Welcome');
  });
  it('upgrades a legacy draft and retains an explicit empty translation', () => {
    const patched = { ...node, ...patchDialogReply(node, 'en', { responseText: '' }) };
    expect(dialogReply(patched, 'en').responseText).toBe('');
    expect(dialogReply(patched, 'en').missingEntityPrompt).toBe('Your device?');
  });

  it.each([
    ['responseText', '欢迎来到 {{location}}'],
    ['missingEntityPrompt', '请选择设备'],
    ['irrelevantResponseText', '请再说一次'],
  ] as const)('edits and clears Chinese %s without changing other translations', (field, text) => {
    const original = {
      ...node,
      translations: {
        en: { responseText: 'Hello', missingEntityPrompt: 'Device?', irrelevantResponseText: 'Please repeat' },
        'zh-CN': { responseText: '你好', missingEntityPrompt: '什么设备？', irrelevantResponseText: '我没听懂' },
        ja: { responseText: 'こんにちは' },
        vi: { responseText: 'Xin chào' },
      },
    };
    const snapshot = structuredClone(original);
    const edit = patchDialogReply(original, 'zh-CN', { [field]: text });
    const edited = { ...original, ...edit };
    expect(edit).toEqual({ translations: { ...original.translations, 'zh-CN': { ...original.translations['zh-CN'], [field]: text } } });
    expect(dialogReply(edited, 'zh-CN')[field]).toBe(text);
    const clear = patchDialogReply(edited, 'zh-CN', { [field]: '' });
    const cleared = { ...edited, ...clear };
    expect(clear).toEqual({ translations: { ...original.translations, 'zh-CN': { ...original.translations['zh-CN'], [field]: '' } } });
    expect(dialogReply(cleared, 'zh-CN')[field]).toBe('');
    expect(cleared.englishResponseText).toBe(original.englishResponseText);
    expect(cleared.englishMissingEntityPrompt).toBe(original.englishMissingEntityPrompt);
    expect(original).toEqual(snapshot);
  });

  it.each([undefined, null])('retains legacy English fields when first adding Chinese to a %s dictionary', translations => {
    const original = { ...node, translations, englishIrrelevantResponseText: 'Please repeat' };
    const edit = patchDialogReply(original, 'zh-CN', { responseText: '你好 {{location}}' });
    const edited = { ...original, ...edit };
    expect(edit).toEqual({ translations: {
      en: { responseText: 'Hello', missingEntityPrompt: 'Your device?', irrelevantResponseText: 'Please repeat' },
      'zh-CN': { responseText: '你好 {{location}}' },
    } });
    expect(dialogReply(edited, 'en')).toEqual(dialogReply(original, 'en'));
    expect(edited.englishResponseText).toBe('Hello');
    expect(edited.englishMissingEntityPrompt).toBe('Your device?');
    expect(edited.englishIrrelevantResponseText).toBe('Please repeat');
    expect(dialogReply(original, 'zh-CN')).toEqual({});
  });

  it('reads the Russian alias and upgrades it when the translation is edited', () => {
    const ru = { responseText: 'Здравствуйте', missingEntityPrompt: 'На сколько дней?' };
    const original = { ...node, translations: { ru, 'fr-FR': { responseText: 'Bonjour' } } };
    expect(dialogReply(original, 'ru-RU')).toEqual(ru);
    const edit = patchDialogReply(original, 'ru-RU', { responseText: 'Чем могу помочь?' });
    expect(edit.translations).toEqual({
      'fr-FR': { responseText: 'Bonjour' },
      'ru-RU': { ...ru, responseText: 'Чем могу помочь?' },
    });
    expect(dialogReply({ ...original, translations: { ...original.translations, 'ru-RU': { responseText: '' } } }, 'ru-RU'))
      .toEqual({ responseText: '' });
  });

  it('uses the French alias only when the canonical translation is absent', () => {
    const fr = { responseText: 'Bonjour', missingEntityPrompt: 'Quel appareil ?' };
    const locales = ['en', 'ja', 'ko', 'zh-CN', 'de', 'es', 'pt', 'it', 'id', 'fil', 'ms', 'th', 'ar', 'ru', 'nl'];
    const otherTranslations = Object.fromEntries(locales.map(code => [code, { responseText: code }]));
    const original = { ...node, translations: { ...otherTranslations, fr } };
    expect(dialogReply(original, 'fr-FR')).toEqual(fr);

    const patch = patchDialogReply(original, 'fr-FR', { responseText: '' });
    const updated = { ...original, ...patch };
    const canonical = { ...fr, responseText: '' };
    expect(dialogReply(updated, 'fr-FR')).toEqual(canonical);
    expect(dialogReply({ ...original, translations: { ...original.translations, 'fr-FR': canonical } }, 'fr-FR'))
      .toEqual(canonical);
    expect(updated.translations).toEqual({ ...otherTranslations, 'fr-FR': canonical });
    expect(Object.keys(updated.translations!).length).toBe(16);
    expect(original.translations.fr).toEqual(fr);
  });

  it('keeps Chinese translations while synchronizing an edited English legacy field', () => {
    const original = { ...node, translations: { 'zh-CN': { responseText: '你好' }, ja: { responseText: 'こんにちは' } } };
    const edit = patchDialogReply(original, 'en', { responseText: 'Welcome' });
    expect(edit.translations?.['zh-CN']).toEqual(original.translations['zh-CN']);
    expect(edit.translations?.ja).toEqual(original.translations.ja);
    expect(edit.translations?.en.responseText).toBe('Welcome');
    expect(edit.englishResponseText).toBe('Welcome');
  });

  it.each([
    ['zh-TW', 'zh-HK', '您好'],
    ['es-ES', 'es', 'Hola'],
    ['pt-PT', 'pt', 'Olá'],
    ['pt-PT', 'pt-BR', 'Olá'],
    ['de-DE', 'de', 'Hallo'],
    ['de-DE', 'de-AT', 'Servus'],
    ['de-DE', 'de-CH', 'Grüezi'],
    ['it-IT', 'it', 'Ciao'],
    ['it-IT', 'it-CH', 'Salve'],
    ['th-TH', 'th', 'สวัสดี'],
    ['hi-IN', 'hi', 'नमस्ते'],
    ['lo-LA', 'lo', 'ສະບາຍດີ'],
    ['km-KH', 'km', 'សួស្តី'],
    ['ar-SA', 'ar', 'مرحباً'],
    ['ar-SA', 'ar-AE', 'أهلاً'],
    ['ar-SA', 'ar-EG', 'أهلاً بكم'],
    ['ar-SA', 'ar-QA', 'مرحباً بكم'],
    ['ar-SA', 'ar-KW', 'حياكم الله'],
    ['ar-SA', 'ar-MA', 'مرحبا'],
    ['ar-SA', 'ar-BH', 'أهلاً وسهلاً'],
    ['ar-SA', 'ar-OM', 'مرحباً في'],
    ['ar-SA', 'ar-JO', 'أهلاً في'],
    ['ar-SA', 'ar-LB', 'أهلاً بكم في'],
    ['ar-SA', 'ar-IQ', 'أهلاً وسهلاً بكم'],
    ['ar-SA', 'ar-TN', 'مرحباً بـ'],
    ['ar-SA', 'ar-DZ', 'مرحبا بكم في'],
    ['ar-SA', 'ar-001', 'مرحباً للجميع'],
    ['ko-KR', 'ko', '안녕하세요'],
  ] as const)('falls back from %s to legacy %s and prefers canonical when present', (canonical, legacy, text) => {
    const legacyOnly = { ...node, translations: { [legacy]: { responseText: text } } };
    expect(dialogReply(legacyOnly, canonical)).toEqual({ responseText: text });

    const both = { ...node, translations: { [legacy]: { responseText: text }, [canonical]: { responseText: `${text}!` } } };
    expect(dialogReply(both, canonical)).toEqual({ responseText: `${text}!` });
  });

  it.each([
    ['zh-TW', 'zh-HK'],
    ['fr-FR', 'fr'],
    ['es-ES', 'es'],
    ['ru-RU', 'ru'],
    ['th-TH', 'th'],
    ['hi-IN', 'hi'],
    ['lo-LA', 'lo'],
    ['km-KH', 'km'],
    ['ar-SA', 'ar'],
    ['ko-KR', 'ko'],
    ['ja-JP', 'ja'],
  ] as const)('removes legacy %s even when canonical %s already exists without touching other legacy keys', (canonical, legacy) => {
    const original = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'zh-HK': { responseText: 'zh-HK-legacy' },
        fr: { responseText: 'fr-legacy' },
        es: { responseText: 'es-legacy' },
        ru: { responseText: 'ru-legacy' },
        th: { responseText: 'th-legacy' },
        hi: { responseText: 'hi-legacy' },
        lo: { responseText: 'lo-legacy' },
        km: { responseText: 'km-legacy' },
        ar: { responseText: 'ar-legacy' },
        ko: { responseText: 'ko-legacy' },
        ja: { responseText: 'ja-legacy' },
        [canonical]: { responseText: 'canonical-before', missingEntityPrompt: 'prompt' },
      },
    };
    const edit = patchDialogReply(original, canonical, { responseText: 'canonical-after' });
    expect(edit.translations?.[legacy]).toBeUndefined();
    expect(edit.translations?.[canonical]).toEqual({ responseText: 'canonical-after', missingEntityPrompt: 'prompt' });
    for (const otherLegacy of ['zh-HK', 'fr', 'es', 'ru', 'th', 'hi', 'lo', 'km', 'ar', 'ko', 'ja'].filter(key => key !== legacy)) {
      expect(edit.translations?.[otherLegacy]).toEqual({ responseText: `${otherLegacy}-legacy` });
    }
  });

  it('migrates zh-HK to zh-TW on edit without dropping zh-CN or other locales', () => {
    const original = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'zh-CN': { responseText: '你好' },
        'zh-HK': { responseText: '您好 {{location}}', missingEntityPrompt: '請問裝置型號？' },
        ja: { responseText: 'こんにちは' },
      },
    };
    expect(dialogReply(original, 'zh-TW')).toEqual({
      responseText: '您好 {{location}}',
      missingEntityPrompt: '請問裝置型號？',
    });
    const edit = patchDialogReply(original, 'zh-TW', { responseText: '歡迎來到 {{location}}' });
    expect(edit.translations).toEqual({
      en: { responseText: 'Hello' },
      'zh-CN': { responseText: '你好' },
      'zh-TW': { responseText: '歡迎來到 {{location}}', missingEntityPrompt: '請問裝置型號？' },
      ja: { responseText: 'こんにちは' },
    });
  });

  it('migrates es to es-ES on edit without dropping other locales', () => {
    const original = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        es: { responseText: 'Hola {{location}}', missingEntityPrompt: '¿Qué dispositivo usas?' },
        'fr-FR': { responseText: 'Bonjour' },
      },
    };
    expect(dialogReply(original, 'es-ES')).toEqual({
      responseText: 'Hola {{location}}',
      missingEntityPrompt: '¿Qué dispositivo usas?',
    });
    const edit = patchDialogReply(original, 'es-ES', { responseText: 'Bienvenido a {{location}}' });
    expect(edit.translations).toEqual({
      en: { responseText: 'Hello' },
      'es-ES': { responseText: 'Bienvenido a {{location}}', missingEntityPrompt: '¿Qué dispositivo usas?' },
      'fr-FR': { responseText: 'Bonjour' },
    });
  });

  it('prefers es-ES over es over es-419 over es-MX on read and deletes all legacy Spanish aliases on patch', () => {
    const mxOnly = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'es-MX': { responseText: 'Qué tal {{location}}', missingEntityPrompt: '¿Qué equipo tienes?' },
        'fr-FR': { responseText: 'Bonjour' },
      },
    };
    expect(dialogReply(mxOnly, 'es-ES')).toEqual({
      responseText: 'Qué tal {{location}}',
      missingEntityPrompt: '¿Qué equipo tienes?',
    });
    const mxEdit = patchDialogReply(mxOnly, 'es-ES', { responseText: 'Hola {{location}}' });
    expect(mxEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'es-ES': { responseText: 'Hola {{location}}', missingEntityPrompt: '¿Qué equipo tienes?' },
      'fr-FR': { responseText: 'Bonjour' },
    });

    const allLegacy = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        es: { responseText: 'es-legacy', missingEntityPrompt: 'prompt-es' },
        'es-419': { responseText: 'latam-legacy' },
        'es-MX': { responseText: 'mx-legacy' },
        fr: { responseText: 'fr-legacy' },
      },
    };
    expect(dialogReply(allLegacy, 'es-ES')).toEqual({
      responseText: 'es-legacy',
      missingEntityPrompt: 'prompt-es',
    });
    const canonicalEdit = patchDialogReply(allLegacy, 'es-ES', { responseText: 'Actualizado' });
    expect(canonicalEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'es-ES': { responseText: 'Actualizado', missingEntityPrompt: 'prompt-es' },
      fr: { responseText: 'fr-legacy' },
    });
  });

  it('prefers pt-PT over pt over pt-BR on read and deletes both legacy Portuguese aliases on patch', () => {
    const ptBrOnly = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'pt-BR': { responseText: 'Oi {{location}}', missingEntityPrompt: 'Qual aparelho?' },
        'es-ES': { responseText: 'Hola' },
      },
    };
    expect(dialogReply(ptBrOnly, 'pt-PT')).toEqual({
      responseText: 'Oi {{location}}',
      missingEntityPrompt: 'Qual aparelho?',
    });
    const ptBrEdit = patchDialogReply(ptBrOnly, 'pt-PT', { responseText: 'Olá {{location}}' });
    expect(ptBrEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'pt-PT': { responseText: 'Olá {{location}}', missingEntityPrompt: 'Qual aparelho?' },
      'es-ES': { responseText: 'Hola' },
    });

    const bothLegacy = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        pt: { responseText: 'Olá {{location}}', missingEntityPrompt: 'Que dispositivo utiliza?' },
        'pt-BR': { responseText: 'Oi {{location}}', missingEntityPrompt: 'Qual aparelho?' },
        es: { responseText: 'es-legacy' },
      },
    };
    expect(dialogReply(bothLegacy, 'pt-PT')).toEqual({
      responseText: 'Olá {{location}}',
      missingEntityPrompt: 'Que dispositivo utiliza?',
    });
    const ptEdit = patchDialogReply(bothLegacy, 'pt-PT', { responseText: 'Bem-vindo a {{location}}' });
    expect(ptEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'pt-PT': { responseText: 'Bem-vindo a {{location}}', missingEntityPrompt: 'Que dispositivo utiliza?' },
      es: { responseText: 'es-legacy' },
    });

    const allThree = {
      ...node,
      translations: {
        'pt-PT': { responseText: 'Canónico', missingEntityPrompt: 'Dispositivo?' },
        pt: { responseText: 'pt-legacy' },
        'pt-BR': { responseText: 'pt-BR-legacy' },
        fr: { responseText: 'fr-legacy' },
      },
    };
    expect(dialogReply(allThree, 'pt-PT')).toEqual({ responseText: 'Canónico', missingEntityPrompt: 'Dispositivo?' });
    const canonicalEdit = patchDialogReply(allThree, 'pt-PT', { responseText: 'Atualizado' });
    expect(canonicalEdit.translations).toEqual({
      'pt-PT': { responseText: 'Atualizado', missingEntityPrompt: 'Dispositivo?' },
      fr: { responseText: 'fr-legacy' },
    });
  });

  it('prefers de-DE over de over de-AT over de-CH on read and deletes all three legacy German aliases on patch', () => {
    const deChOnly = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'de-CH': { responseText: 'Grüezi {{location}}', missingEntityPrompt: 'Welches Gerät?' },
        'es-ES': { responseText: 'Hola' },
      },
    };
    expect(dialogReply(deChOnly, 'de-DE')).toEqual({
      responseText: 'Grüezi {{location}}',
      missingEntityPrompt: 'Welches Gerät?',
    });
    const deChEdit = patchDialogReply(deChOnly, 'de-DE', { responseText: 'Hallo {{location}}' });
    expect(deChEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'de-DE': { responseText: 'Hallo {{location}}', missingEntityPrompt: 'Welches Gerät?' },
      'es-ES': { responseText: 'Hola' },
    });

    const atAndCh = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'de-AT': { responseText: 'Servus {{location}}', missingEntityPrompt: 'Gerät (AT)?' },
        'de-CH': { responseText: 'Grüezi {{location}}', missingEntityPrompt: 'Gerät (CH)?' },
      },
    };
    expect(dialogReply(atAndCh, 'de-DE')).toEqual({
      responseText: 'Servus {{location}}',
      missingEntityPrompt: 'Gerät (AT)?',
    });
    const atEdit = patchDialogReply(atAndCh, 'de-DE', { responseText: 'Guten Tag {{location}}' });
    expect(atEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'de-DE': { responseText: 'Guten Tag {{location}}', missingEntityPrompt: 'Gerät (AT)?' },
    });

    const allLegacy = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        de: { responseText: 'Hallo {{location}}', missingEntityPrompt: 'Welches Gerät nutzen Sie?' },
        'de-AT': { responseText: 'Servus {{location}}', missingEntityPrompt: 'Gerät (AT)?' },
        'de-CH': { responseText: 'Grüezi {{location}}', missingEntityPrompt: 'Gerät (CH)?' },
        es: { responseText: 'es-legacy' },
      },
    };
    expect(dialogReply(allLegacy, 'de-DE')).toEqual({
      responseText: 'Hallo {{location}}',
      missingEntityPrompt: 'Welches Gerät nutzen Sie?',
    });
    const deEdit = patchDialogReply(allLegacy, 'de-DE', { responseText: 'Willkommen in {{location}}' });
    expect(deEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'de-DE': { responseText: 'Willkommen in {{location}}', missingEntityPrompt: 'Welches Gerät nutzen Sie?' },
      es: { responseText: 'es-legacy' },
    });

    const allFour = {
      ...node,
      translations: {
        'de-DE': { responseText: 'Kanonisch', missingEntityPrompt: 'Gerät?' },
        de: { responseText: 'de-legacy' },
        'de-AT': { responseText: 'de-AT-legacy' },
        'de-CH': { responseText: 'de-CH-legacy' },
        fr: { responseText: 'fr-legacy' },
      },
    };
    expect(dialogReply(allFour, 'de-DE')).toEqual({ responseText: 'Kanonisch', missingEntityPrompt: 'Gerät?' });
    const canonicalEdit = patchDialogReply(allFour, 'de-DE', { responseText: 'Aktualisiert' });
    expect(canonicalEdit.translations).toEqual({
      'de-DE': { responseText: 'Aktualisiert', missingEntityPrompt: 'Gerät?' },
      fr: { responseText: 'fr-legacy' },
    });
  });

  it('prefers it-IT over it over it-CH on read and deletes both legacy Italian aliases on patch', () => {
    const itChOnly = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'it-CH': { responseText: 'Salve {{location}}', missingEntityPrompt: 'Quale dispositivo?' },
        'es-ES': { responseText: 'Hola' },
      },
    };
    expect(dialogReply(itChOnly, 'it-IT')).toEqual({
      responseText: 'Salve {{location}}',
      missingEntityPrompt: 'Quale dispositivo?',
    });
    const itChEdit = patchDialogReply(itChOnly, 'it-IT', { responseText: 'Ciao {{location}}' });
    expect(itChEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'it-IT': { responseText: 'Ciao {{location}}', missingEntityPrompt: 'Quale dispositivo?' },
      'es-ES': { responseText: 'Hola' },
    });

    const bothLegacy = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        it: { responseText: 'Ciao {{location}}', missingEntityPrompt: 'Quale dispositivo utilizza?' },
        'it-CH': { responseText: 'Salve {{location}}', missingEntityPrompt: 'Quale dispositivo (CH)?' },
        es: { responseText: 'es-legacy' },
      },
    };
    expect(dialogReply(bothLegacy, 'it-IT')).toEqual({
      responseText: 'Ciao {{location}}',
      missingEntityPrompt: 'Quale dispositivo utilizza?',
    });
    const itEdit = patchDialogReply(bothLegacy, 'it-IT', { responseText: 'Benvenuto a {{location}}' });
    expect(itEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'it-IT': { responseText: 'Benvenuto a {{location}}', missingEntityPrompt: 'Quale dispositivo utilizza?' },
      es: { responseText: 'es-legacy' },
    });

    const allThree = {
      ...node,
      translations: {
        'it-IT': { responseText: 'Canonico', missingEntityPrompt: 'Dispositivo?' },
        it: { responseText: 'it-legacy' },
        'it-CH': { responseText: 'it-CH-legacy' },
        fr: { responseText: 'fr-legacy' },
      },
    };
    expect(dialogReply(allThree, 'it-IT')).toEqual({ responseText: 'Canonico', missingEntityPrompt: 'Dispositivo?' });
    const canonicalEdit = patchDialogReply(allThree, 'it-IT', { responseText: 'Aggiornato' });
    expect(canonicalEdit.translations).toEqual({
      'it-IT': { responseText: 'Aggiornato', missingEntityPrompt: 'Dispositivo?' },
      fr: { responseText: 'fr-legacy' },
    });
  });

  it.each([
    ['hi-IN', 'hi', 'नमस्ते {{location}}', 'कौन सा फ़ोन?'],
    ['lo-LA', 'lo', 'ສະບາຍດີ {{location}}', 'ໃຊ້ໂທລະສັບລຸ້ນໃດ?'],
    ['km-KH', 'km', 'សួស្តី {{location}}', 'តើលោកអ្នកប្រើទូរសព្ទម៉ូដែលណា?'],
  ] as const)('migrates legacy %s (%s) on patch without dropping other locales', (canonical, legacy, initialText, promptText) => {
    const original = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        [legacy]: { responseText: initialText, missingEntityPrompt: promptText },
        'fr-FR': { responseText: 'Bonjour' },
      },
    };
    expect(dialogReply(original, canonical)).toEqual({ responseText: initialText, missingEntityPrompt: promptText });
    const edit = patchDialogReply(original, canonical, { responseText: `${initialText}!` });
    expect(edit.translations).toEqual({
      en: { responseText: 'Hello' },
      [canonical]: { responseText: `${initialText}!`, missingEntityPrompt: promptText },
      'fr-FR': { responseText: 'Bonjour' },
    });
  });

  it('prefers ar-SA over all 14 legacy Arabic aliases on read and removes every Arabic alias on patch', () => {
    const aliases = ['ar', 'ar-AE', 'ar-EG', 'ar-QA', 'ar-KW', 'ar-MA', 'ar-BH', 'ar-OM', 'ar-JO', 'ar-LB', 'ar-IQ', 'ar-TN', 'ar-DZ', 'ar-001'] as const;
    const allLegacy = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        ...Object.fromEntries(aliases.map(alias => [alias, { responseText: `${alias}-text`, missingEntityPrompt: `${alias}-prompt` }])),
        'fr-FR': { responseText: 'Bonjour' },
      },
    };
    expect(dialogReply(allLegacy, 'ar-SA')).toEqual({ responseText: 'ar-text', missingEntityPrompt: 'ar-prompt' });
    const edit = patchDialogReply(allLegacy, 'ar-SA', { responseText: 'مرحباً بكم في {{location}}' });
    expect(edit.translations).toEqual({
      en: { responseText: 'Hello' },
      'ar-SA': { responseText: 'مرحباً بكم في {{location}}', missingEntityPrompt: 'ar-prompt' },
      'fr-FR': { responseText: 'Bonjour' },
    });

    const regionalOnly = {
      ...node,
      translations: {
        en: { responseText: 'Hello' },
        'ar-001': { responseText: 'باقة {{location}}' },
      },
    };
    expect(dialogReply(regionalOnly, 'ar-SA')).toEqual({ responseText: 'باقة {{location}}' });
    const regionalEdit = patchDialogReply(regionalOnly, 'ar-SA', { missingEntityPrompt: 'كم يوماً؟' });
    expect(regionalEdit.translations).toEqual({
      en: { responseText: 'Hello' },
      'ar-SA': { responseText: 'باقة {{location}}', missingEntityPrompt: 'كم يوماً؟' },
    });
  });
});
