/**
 * Static accessibility checks for Angular templates.
 *
 * The audit reads template source (inline `template:` strings or
 * `templateUrl` files) without rendering it, so it runs in plain Vitest with
 * no browser. It covers the rules that can be decided from markup alone:
 * labelled form controls, button and link semantics, keyboard reachability of
 * click handlers, heading order and error messages tied to their fields.
 * Colour contrast and focus order still need a browser check.
 */

/** One problem found in a template. */
export interface A11yIssue {
  rule: A11yRule;
  /** 1-based line in the template source. */
  line: number;
  message: string;
}

export type A11yRule =
  | 'control-label'
  | 'button-type'
  | 'button-name'
  | 'link-target'
  | 'img-alt'
  | 'positive-tabindex'
  | 'click-not-interactive'
  | 'heading-order'
  | 'duplicate-id'
  | 'invalid-without-description'
  | 'radio-group-name'
  | 'reference-target';

export const A11Y_RULES: Readonly<Record<A11yRule, string>> = {
  'control-label': 'Form fields have a label (wrapping <label>, <label for>, aria-label or aria-labelledby).',
  'button-type': 'Buttons declare type="button" or type="submit" so they never submit a form by accident.',
  'button-name': 'Buttons have visible text or an aria-label.',
  'link-target': 'Links have href or routerLink (otherwise use a button).',
  'img-alt': 'Images have alt text (empty alt for decoration).',
  'positive-tabindex': 'No positive tabindex: the DOM order is the focus order.',
  'click-not-interactive':
    'Click handlers sit on buttons, links or form controls, or on elements with a role and tabindex.',
  'heading-order': 'Heading levels never skip downwards (h1 → h3) and a page has one h1.',
  'duplicate-id': 'Static ids are unique within a template.',
  'invalid-without-description': 'Fields marked aria-invalid point to their error text with aria-describedby.',
  'reference-target': 'Static aria-describedby, aria-labelledby and label for ids name an element in the same template.',
  'radio-group-name': 'Radio and checkbox groups sit in a <fieldset> with a <legend> or a role="group"/"radiogroup" with a name.',
};

/** A parsed start tag. Attribute keys keep Angular binding syntax (`[id]`, `(click)`). */
export interface TemplateElement {
  name: string;
  attrs: Map<string, string>;
  line: number;
  parent: TemplateElement | null;
  /** Concatenated text (incl. interpolations) of the element's descendants. */
  text: string;
  children: TemplateElement[];
}

const VOID_ELEMENTS = new Set([
  'area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'source', 'track', 'wbr',
]);

const INTERACTIVE = new Set(['a', 'button', 'input', 'select', 'textarea', 'summary', 'option', 'label']);

/**
 * Parses template markup into an element tree. Angular control flow
 * (`@if (...) {`, `}`) is treated as text; elements inside any branch are
 * all kept, which is what a static audit wants.
 */
export function parseTemplate(source: string): TemplateElement[] {
  const roots: TemplateElement[] = [];
  const stack: TemplateElement[] = [];
  let i = 0;
  let line = 1;

  const addText = (text: string) => {
    for (const el of stack) {
      el.text += text;
    }
  };

  while (i < source.length) {
    const ch = source[i];
    if (ch !== '<') {
      const next = source.indexOf('<', i);
      const end = next === -1 ? source.length : next;
      const text = source.slice(i, end);
      addText(text);
      line += countNewlines(text);
      i = end;
      continue;
    }
    if (source.startsWith('<!--', i)) {
      const end = source.indexOf('-->', i + 4);
      const stop = end === -1 ? source.length : end + 3;
      line += countNewlines(source.slice(i, stop));
      i = stop;
      continue;
    }
    if (source[i + 1] === '/') {
      const end = source.indexOf('>', i);
      const name = source.slice(i + 2, end).trim().toLowerCase();
      // Pop up to the matching element; tolerate stray closers.
      const index = findLastIndex(stack, (el) => el.name === name);
      if (index !== -1) {
        stack.length = index;
      }
      i = end + 1;
      continue;
    }
    const nameMatch = /^<([a-zA-Z][\w-]*)/.exec(source.slice(i));
    if (!nameMatch) {
      addText('<');
      i += 1;
      continue;
    }
    const startLine = line;
    const name = nameMatch[1].toLowerCase();
    let j = i + nameMatch[0].length;
    const attrs = new Map<string, string>();
    let selfClosing = false;
    while (j < source.length) {
      while (j < source.length && /\s/.test(source[j])) {
        if (source[j] === '\n') line += 1;
        j += 1;
      }
      if (source[j] === '>') {
        j += 1;
        break;
      }
      if (source[j] === '/' && source[j + 1] === '>') {
        selfClosing = true;
        j += 2;
        break;
      }
      const keyStart = j;
      while (j < source.length && !/[\s=>]/.test(source[j]) && !(source[j] === '/' && source[j + 1] === '>')) {
        j += 1;
      }
      const key = source.slice(keyStart, j);
      let value = '';
      if (source[j] === '=') {
        j += 1;
        const quote = source[j];
        if (quote === '"' || quote === "'") {
          const close = source.indexOf(quote, j + 1);
          value = source.slice(j + 1, close);
          line += countNewlines(value);
          j = close + 1;
        } else {
          const valueStart = j;
          while (j < source.length && !/[\s>]/.test(source[j])) j += 1;
          value = source.slice(valueStart, j);
        }
      }
      if (key) attrs.set(key, value);
    }
    const parent = stack.length > 0 ? stack[stack.length - 1] : null;
    const element: TemplateElement = { name, attrs, line: startLine, parent, text: '', children: [] };
    if (parent) parent.children.push(element);
    else roots.push(element);
    if (!selfClosing && !VOID_ELEMENTS.has(name)) {
      stack.push(element);
    }
    i = j;
  }
  return roots;
}

/** Runs every rule over one template. Issues are sorted by line, then rule. */
export function auditTemplate(source: string, options: { page?: boolean } = {}): A11yIssue[] {
  const roots = parseTemplate(source);
  const all = flatten(roots);
  const issues: A11yIssue[] = [];
  const add = (rule: A11yRule, el: TemplateElement, message: string) =>
    issues.push({ rule, line: el.line, message });

  const labelTargets = new Set<string>();
  for (const el of all) {
    if (el.name === 'label') {
      const target = attr(el, 'for') ?? attr(el, 'attr.for');
      if (target) labelTargets.add(target);
    }
  }

  const staticIds = new Map<string, TemplateElement>();
  for (const el of all) {
    const id = el.attrs.get('id');
    if (id === undefined) continue;
    const previous = staticIds.get(id);
    if (previous) {
      add('duplicate-id', el, `id "${id}" is already used on line ${previous.line}`);
    } else {
      staticIds.set(id, el);
    }
  }

  const knownIds = new Set(staticIds.keys());
  for (const el of all) {
    for (const key of ['aria-describedby', 'aria-labelledby', 'for']) {
      const value = el.attrs.get(key);
      if (value === undefined) continue;
      for (const ref of value.split(/\s+/).filter(Boolean)) {
        if (!knownIds.has(ref)) {
          add('reference-target', el, `${key}="${ref}" names no element in this template`);
        }
      }
    }
  }

  for (const el of all) {
    const tabindex = attr(el, 'tabindex');
    if (tabindex !== undefined && /^\d+$/.test(tabindex) && Number(tabindex) > 0) {
      add('positive-tabindex', el, `<${el.name}> has tabindex="${tabindex}"`);
    }

    if (isFormControl(el)) {
      const id = attr(el, 'id');
      const named =
        hasAncestor(el, 'label') ||
        (id !== undefined && labelTargets.has(id)) ||
        hasAttr(el, 'aria-label') ||
        hasAttr(el, 'aria-labelledby');
      if (!named) {
        add('control-label', el, `<${describe(el)}> has no label`);
      }
      if (hasAttr(el, 'aria-invalid') && !hasAttr(el, 'aria-describedby')) {
        add('invalid-without-description', el, `<${describe(el)}> sets aria-invalid but no aria-describedby`);
      }
      const type = (el.attrs.get('type') ?? '').toLowerCase();
      if ((type === 'radio' || type === 'checkbox') && countSiblingsOfType(el, type) > 1 && !inNamedGroup(el)) {
        add('radio-group-name', el, `<${describe(el)}> is one of several ${type}es without a named group`);
      }
    }

    if (el.name === 'button') {
      const type = el.attrs.get('type');
      if (type !== 'button' && type !== 'submit' && type !== 'reset' && !el.attrs.has('[type]')) {
        add('button-type', el, '<button> has no type');
      }
      if (!hasText(el) && !hasAttr(el, 'aria-label') && !hasAttr(el, 'aria-labelledby')) {
        add('button-name', el, '<button> has no text or aria-label');
      }
    }

    if (el.name === 'a' && !hasAttr(el, 'href') && !hasAttr(el, 'routerlink') && !hasAttr(el, 'routerLink')) {
      add('link-target', el, '<a> has neither href nor routerLink');
    }

    if (el.name === 'img' && !hasAttr(el, 'alt')) {
      add('img-alt', el, '<img> has no alt');
    }

    if (el.attrs.has('(click)') && !INTERACTIVE.has(el.name)) {
      const ok = hasAttr(el, 'role') && hasAttr(el, 'tabindex');
      if (!ok) {
        add('click-not-interactive', el, `(click) on <${el.name}> without role and tabindex`);
      }
    }
  }

  const headings = all.filter((el) => /^h[1-6]$/.test(el.name));
  let previous = 0;
  for (const h of headings) {
    const level = Number(h.name[1]);
    if (previous > 0 && level > previous + 1) {
      add('heading-order', h, `<${h.name}> follows <h${previous}>`);
    }
    previous = level;
  }
  if (options.page) {
    const h1s = headings.filter((h) => h.name === 'h1');
    if (h1s.length === 0) {
      issues.push({ rule: 'heading-order', line: 1, message: 'page has no <h1>' });
    } else if (headings[0].name !== 'h1') {
      add('heading-order', headings[0], `page starts with <${headings[0].name}> before its <h1>`);
    }
  }

  return issues.sort((a, b) => a.line - b.line || a.rule.localeCompare(b.rule));
}

function isFormControl(el: TemplateElement): boolean {
  if (el.name === 'select' || el.name === 'textarea') return true;
  if (el.name !== 'input') return false;
  const type = (el.attrs.get('type') ?? 'text').toLowerCase();
  return !['hidden', 'submit', 'button', 'reset', 'image'].includes(type);
}

/** Value of a plain attribute or of its `[name]` / `[attr.name]` binding. */
function attr(el: TemplateElement, name: string): string | undefined {
  return el.attrs.get(name) ?? el.attrs.get(`[${name}]`) ?? el.attrs.get(`[attr.${name}]`);
}

function hasAttr(el: TemplateElement, name: string): boolean {
  return attr(el, name) !== undefined;
}

function hasAncestor(el: TemplateElement, name: string): boolean {
  for (let p = el.parent; p; p = p.parent) {
    if (p.name === name) return true;
  }
  return false;
}

function inNamedGroup(el: TemplateElement): boolean {
  for (let p = el.parent; p; p = p.parent) {
    if (p.name === 'fieldset' && p.children.some((c) => c.name === 'legend')) return true;
    const role = attr(p, 'role');
    if ((role === 'group' || role === 'radiogroup') && (hasAttr(p, 'aria-label') || hasAttr(p, 'aria-labelledby'))) {
      return true;
    }
  }
  return false;
}

/**
 * Counts inputs of the same type that share this control's closest
 * fieldset/role group/root, so a single consent checkbox is not a "group".
 * A control repeated by `@for` counts as a group of two.
 */
function countSiblingsOfType(el: TemplateElement, type: string): number {
  let scope: TemplateElement | null = el.parent;
  while (scope && scope.name !== 'fieldset' && !hasAttr(scope, 'role') && scope.name !== 'form') {
    scope = scope.parent;
  }
  const within = scope ? flatten(scope.children) : [el];
  const count = within.filter((c) => c.name === 'input' && (c.attrs.get('type') ?? '').toLowerCase() === type).length;
  const repeated = scope ? /@for\s*\(/.test(scope.text) : false;
  return repeated ? Math.max(count, 2) : count;
}

function hasText(el: TemplateElement): boolean {
  return el.text.replace(/@\w+[^{]*\{|\}/g, '').trim().length > 0;
}

function describe(el: TemplateElement): string {
  const id = attr(el, 'id');
  const name = attr(el, 'name');
  const type = el.attrs.get('type');
  return [el.name, type ? `type=${type}` : '', id ? `id=${id}` : name ? `name=${name}` : '']
    .filter(Boolean)
    .join(' ');
}

function flatten(elements: TemplateElement[]): TemplateElement[] {
  const out: TemplateElement[] = [];
  const walk = (list: TemplateElement[]) => {
    for (const el of list) {
      out.push(el);
      walk(el.children);
    }
  };
  walk(elements);
  return out;
}

function countNewlines(text: string): number {
  let n = 0;
  for (const c of text) if (c === '\n') n += 1;
  return n;
}

function findLastIndex<T>(list: T[], predicate: (item: T) => boolean): number {
  for (let k = list.length - 1; k >= 0; k -= 1) {
    if (predicate(list[k])) return k;
  }
  return -1;
}
