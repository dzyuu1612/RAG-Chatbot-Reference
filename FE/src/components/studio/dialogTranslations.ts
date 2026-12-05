import type { StudioDialogNode, StudioDialogReply } from '../../api/blueAiApi';

const legacyShortLocales: Record<string, string> = {
  'zh-TW': 'zh-HK',
  'fr-FR': 'fr',
  'es-ES': 'es',
  'ru-RU': 'ru',
  'th-TH': 'th',
  'ko-KR': 'ko',
  'ja-JP': 'ja',
};

export function dialogReply(node: StudioDialogNode, locale: string): StudioDialogReply {
  if (node.translations != null) {
    const legacy = legacyShortLocales[locale];
    return node.translations[locale] ?? (legacy ? node.translations[legacy] : undefined) ?? {};
  }
  return locale === 'en' ? {
    responseText: node.englishResponseText,
    missingEntityPrompt: node.englishMissingEntityPrompt,
    irrelevantResponseText: node.englishIrrelevantResponseText,
  } : {};
}

export function patchDialogReply(node: StudioDialogNode, locale: string, patch: StudioDialogReply): Partial<StudioDialogNode> {
  const translations: Record<string, StudioDialogReply> = node.translations == null ? { en: dialogReply(node, 'en') } : { ...node.translations };
  const reply = { ...dialogReply(node, locale), ...patch };
  const legacy = legacyShortLocales[locale];
  if (legacy) delete translations[legacy];
  translations[locale] = reply;
  return {
    translations,
    ...(locale === 'en' ? {
      englishResponseText: reply.responseText ?? '',
      englishMissingEntityPrompt: reply.missingEntityPrompt ?? '',
      englishIrrelevantResponseText: reply.irrelevantResponseText ?? '',
    } : {}),
  };
}
