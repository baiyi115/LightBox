import type { Component } from 'vue'
import {
  ArrowUpDown,
  BookOpen,
  Cpu,
  FilePlus,
  FileText,
  Image,
  LayoutGrid,
  List,
  MessageCircle,
  MessageSquareText,
  Minus,
  Pencil,
  Send,
  Sparkles,
  SquareCheck,
  StickyNote,
  TriangleAlert,
} from '@lucide/vue'

export interface SlashCommand {
  key: string
  label: string
  hint: string
  group: string
  icon: Component
  shortcut?: string
  markdown?: string
  run?: () => Promise<void>
}

export interface SlashCommandGroup {
  label: string
  commands: SlashCommand[]
}

export interface SlashCommandHooks {
  insertImageFromPicker: () => Promise<void>
  createSubPage: () => Promise<void>
  runAiSlashCommand: (op: string) => Promise<void>
}

export function buildSlashCommands(hooks: SlashCommandHooks): SlashCommand[] {
  return [
    {
      key: 'heading',
      label: '标题 2',
      hint: '中等大小的章节标题',
      group: '基础区块',
      icon: Pencil,
      shortcut: '##',
      markdown: '## 标题\n',
    },
    {
      key: 'heading-1',
      label: '标题 1',
      hint: '页面中的大标题',
      group: '基础区块',
      icon: BookOpen,
      shortcut: '#',
      markdown: '# 标题\n',
    },
    {
      key: 'heading-3',
      label: '标题 3',
      hint: '更轻量的小标题',
      group: '基础区块',
      icon: StickyNote,
      shortcut: '###',
      markdown: '### 标题\n',
    },
    {
      key: 'todo',
      label: '待办',
      hint: '插入待办清单',
      group: '列表',
      icon: SquareCheck,
      shortcut: '[]',
      markdown: '- [ ] 待办事项\n',
    },
    {
      key: 'list',
      label: '项目符号列表',
      hint: '创建简单列表',
      group: '列表',
      icon: List,
      shortcut: '-',
      markdown: '- 列表项\n',
    },
    {
      key: 'ordered-list',
      label: '有序列表',
      hint: '创建编号列表',
      group: '列表',
      icon: ArrowUpDown,
      shortcut: '1.',
      markdown: '1. 列表项\n',
    },
    {
      key: 'quote',
      label: '引用',
      hint: '插入引用块',
      group: '基础区块',
      icon: MessageSquareText,
      shortcut: '>',
      markdown: '> 引用内容\n',
    },
    {
      key: 'callout',
      label: '提示块',
      hint: '插入 callout 提示',
      group: '基础区块',
      icon: TriangleAlert,
      markdown: '> [!NOTE]\n> 重点说明\n',
    },
    {
      key: 'code',
      label: '代码块',
      hint: '插入 fenced code block',
      group: '基础区块',
      icon: Cpu,
      shortcut: '```',
      markdown: '```java\n\n```\n',
    },
    {
      key: 'table',
      label: '表格',
      hint: '插入可编辑 Markdown 表格',
      group: '媒体与数据',
      icon: LayoutGrid,
      markdown:
        '| 列 A | 列 B | 列 C | 列 D |\n| --- | --- | --- | --- |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n',
    },
    {
      key: 'image',
      label: '图片',
      hint: '上传图片并插入',
      group: '媒体与数据',
      icon: Image,
      run: hooks.insertImageFromPicker,
    },
    {
      key: 'divider',
      label: '分割线',
      hint: '插入水平分割线',
      group: '基础区块',
      icon: Minus,
      shortcut: '---',
      markdown: '\n---\n',
    },
    {
      key: 'subpage',
      label: '子页面',
      hint: '在当前页面下新建子页面',
      group: '媒体与数据',
      icon: FilePlus,
      run: hooks.createSubPage,
    },
    {
      key: 'ai-summarize',
      label: 'AI 总结',
      hint: '总结当前笔记，结果插入光标处',
      group: 'AI',
      icon: Sparkles,
      run: () => hooks.runAiSlashCommand('summarize'),
    },
    {
      key: 'ai-translate',
      label: 'AI 翻译',
      hint: '翻译当前笔记为英文',
      group: 'AI',
      icon: Send,
      run: () => hooks.runAiSlashCommand('translate'),
    },
    {
      key: 'ai-expand',
      label: 'AI 扩写',
      hint: '基于当前笔记扩展内容',
      group: 'AI',
      icon: MessageCircle,
      run: () => hooks.runAiSlashCommand('expand'),
    },
    {
      key: 'ai-continue',
      label: 'AI 续写',
      hint: '基于当前笔记续写',
      group: 'AI',
      icon: FileText,
      run: () => hooks.runAiSlashCommand('continue'),
    },
  ]
}

export function groupSlashCommands(commands: SlashCommand[]): SlashCommandGroup[] {
  const groups: SlashCommandGroup[] = []
  for (const command of commands) {
    const existing = groups.find((group) => group.label === command.group)
    if (existing) existing.commands.push(command)
    else groups.push({ label: command.group, commands: [command] })
  }
  return groups
}
