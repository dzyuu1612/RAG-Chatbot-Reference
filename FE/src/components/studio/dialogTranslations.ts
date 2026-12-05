import type { StudioDialogNode, StudioDialogReply } from '../../api/blueAiApi';

export const legacyShortLocales: Record<string, readonly string[]> = {
  'zh-TW': ['zh-HK'],
  'fr-FR': ['fr'],
  'es-ES': ['es', 'es-419', 'es-MX'],
  'pt-PT': ['pt', 'pt-BR'],
  'de-DE': ['de', 'de-AT', 'de-CH'],
  'it-IT': ['it', 'it-CH'],
  'ru-RU': ['ru'],
  'th-TH': ['th'],
  'hi-IN': ['hi'],
  'lo-LA': ['lo'],
  'km-KH': ['km'],
  'ar-SA': ['ar', 'ar-AE', 'ar-EG', 'ar-QA', 'ar-KW', 'ar-MA', 'ar-BH', 'ar-OM', 'ar-JO', 'ar-LB', 'ar-IQ', 'ar-TN', 'ar-DZ', 'ar-001'],
  'ko-KR': ['ko'],
  'ja-JP': ['ja'],
};

export const hiddenDialogLocales = new Set<string>([
  'vi',
  ...Object.values(legacyShortLocales).flat(),
]);

export function dialogReply(node: StudioDialogNode, locale: string): StudioDialogReply {
  if (node.translations != null) {
    const canonical = node.translations[locale];
    if (canonical != null) return canonical;
    const legacy = legacyShortLocales[locale]?.find(key => node.translations?.[key] != null);
    return (legacy ? node.translations[legacy] : undefined) ?? {};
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
  for (const legacy of legacyShortLocales[locale] ?? []) {
    delete translations[legacy];
  }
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
