import { readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

import { describe, expect, it } from 'vitest';

import { auditTemplate } from './template-audit';

/**
 * Audits every component template in the app. A component counts as a page
 * (one h1 required) when its selector is routed from `app.routes.ts`.
 */
const appDir = join(dirname(fileURLToPath(import.meta.url)), '..', 'app');

interface ComponentTemplate {
  file: string;
  className: string;
  source: string;
  /** Line in `file` where the template starts, to report real positions. */
  firstLine: number;
}

function componentFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return componentFiles(path);
    return name.endsWith('.component.ts') ? [path] : [];
  });
}

function loadTemplate(file: string): ComponentTemplate {
  const ts = readFileSync(file, 'utf8');
  const className = /export class (\w+)/.exec(ts)?.[1] ?? file;
  const inline = /template:\s*`([\s\S]*?)`,?\s*\n\s*(?:styles|styleUrl|host|changeDetection|\})/.exec(ts);
  if (inline) {
    const firstLine = ts.slice(0, inline.index + inline[0].indexOf('`')).split('\n').length;
    return { file, className, source: inline[1], firstLine };
  }
  const url = /templateUrl:\s*'([^']+)'/.exec(ts);
  if (!url) throw new Error(`${file}: no template found`);
  const html = join(dirname(file), url[1]);
  return { file: html, className, source: readFileSync(html, 'utf8'), firstLine: 1 };
}

const routes = readFileSync(join(appDir, 'app.routes.ts'), 'utf8');
const templates = componentFiles(appDir).map(loadTemplate);

describe('component templates', () => {
  it('finds every component', () => {
    expect(templates.length).toBeGreaterThanOrEqual(17);
  });

  for (const t of templates) {
    const page = new RegExp(`\\b${t.className}\\b`).test(routes) && t.className !== 'ShellComponent';
    it(`${relative(appDir, t.file)} passes the static accessibility rules`, () => {
      const issues = auditTemplate(t.source, { page }).map(
        (issue) => `${relative(appDir, t.file)}:${issue.line + t.firstLine - 1} ${issue.rule}: ${issue.message}`,
      );
      expect(issues).toEqual([]);
    });
  }
});

describe('index.html', () => {
  const index = readFileSync(join(appDir, '..', 'index.html'), 'utf8');

  it('declares the page language and a responsive viewport', () => {
    expect(index).toMatch(/<html lang="[a-z]{2}(-[A-Z]{2})?"/);
    expect(index).toMatch(/name="viewport" content="[^"]*width=device-width/);
    expect(index).not.toMatch(/user-scalable=no|maximum-scale=1/);
  });

  it('has a document title', () => {
    expect(index).toMatch(/<title>[^<]+<\/title>/);
  });
});

/**
 * Focus must stay visible. `outline: none` is only allowed on elements that
 * receive focus programmatically (tabindex="-1" landmarks such as <main>),
 * and the global stylesheet must draw a :focus-visible outline.
 */
describe('focus styles', () => {
  const srcDir = join(appDir, '..');
  const PROGRAMMATIC_FOCUS_ONLY = new Set(['main']);

  function cssFiles(dir: string): string[] {
    return readdirSync(dir).flatMap((name) => {
      const path = join(dir, name);
      if (statSync(path).isDirectory()) return cssFiles(path);
      return name.endsWith('.css') ? [path] : [];
    });
  }

  it('draws a visible :focus-visible outline globally', () => {
    const global = readFileSync(join(srcDir, 'styles.css'), 'utf8');
    expect(global).toMatch(/:focus-visible\s*\{[^}]*outline:\s*\d+px solid/);
  });

  it('never removes the outline from keyboard-focusable elements', () => {
    const removed: string[] = [];
    for (const file of cssFiles(srcDir)) {
      const css = readFileSync(file, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
      for (const rule of css.matchAll(/([^{}]+)\{([^}]*)\}/g)) {
        if (!/outline:\s*(none|0)\b/.test(rule[2])) continue;
        for (const selector of rule[1].split(',').map((s) => s.trim())) {
          if (!PROGRAMMATIC_FOCUS_ONLY.has(selector)) removed.push(`${relative(srcDir, file)}: ${selector}`);
        }
      }
    }
    expect(removed).toEqual([]);
  });
});
