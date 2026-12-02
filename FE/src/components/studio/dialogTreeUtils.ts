import type { StudioDialogNode } from '../../api/blueAiApi';

export interface DialogTreeRow {
  node: StudioDialogNode;
  index: number;
  depth: number;
}

/** Flattens dialog nodes into depth-annotated tree order sorted by priority per parent. */
export function buildDialogTree(nodes: StudioDialogNode[]): DialogTreeRow[] {
  const rows: DialogTreeRow[] = [];
  const visited = new Set<number>();

  const visit = (parentName: string, depth: number) =>
    nodes
      .map((node, index) => ({ node, index }))
      .filter(item => (item.node.parentNode || '') === parentName)
      .sort((left, right) => left.node.priority - right.node.priority)
      .forEach(item => {
        if (visited.has(item.index)) return;
        visited.add(item.index);
        rows.push({ ...item, depth });
        visit(item.node.name, depth + 1);
      });

  visit('', 0);
  nodes.forEach((node, index) => {
    if (!visited.has(index)) rows.push({ node, index, depth: 0 });
  });
  return rows;
}

/** Collects all descendant node names under the given parent node while guarding cycles. */
export function collectDialogDescendants(nodes: StudioDialogNode[], parentName: string): Set<string> {
  const result = new Set<string>();
  const visit = (name: string) =>
    nodes
      .filter(node => node.parentNode === name)
      .forEach(node => {
        if (result.has(node.name)) return;
        result.add(node.name);
        visit(node.name);
      });

  visit(parentName);
  return result;
}

/** Formats the concise summary line displayed beneath a dialog node in the tree list. */
export function dialogNodeSubtitle(node: StudioDialogNode, nodes: StudioDialogNode[]): string {
  if (node.type === 'FOLDER') {
    return `${nodes.filter(item => item.parentNode === node.name).length} bước con`;
  }
  const action = node.nextStep === 'SKIP_USER_INPUT'
    ? 'Tự động tiếp tục'
    : node.nextStep === 'JUMP_TO'
      ? `Chuyển đến ${node.jumpToNode || '…'}`
      : 'Chờ người dùng trả lời';
  const roleLabel = node.type === 'ROUTE'
    ? `#${node.matchIntent || 'chưa_chọn'}`
    : node.type === 'WELCOME'
      ? 'Chào mở đầu'
      : 'Dự phòng khi chưa hiểu';
  return `${roleLabel} · ${action}`;
}
