import { describe, expect, it } from 'vitest';

import { A11Y_RULES, A11yRule, auditTemplate, parseTemplate } from './template-audit';

const rules = (source: string, page = false): A11yRule[] => auditTemplate(source, { page }).map((i) => i.rule);

describe('parseTemplate', () => {
  it('keeps Angular bindings, nesting and line numbers', () => {
    const [form] = parseTemplate(`<form (ngSubmit)="save()">
  @if (a > b) {
    <label>Name <input [id]="'x-' + i" name="n" /></label>
  }
</form>`);
    expect(form.name).toBe('form');
    const label = form.children[0];
    expect(label.name).toBe('label');
    expect(label.line).toBe(3);
    const input = label.children[0];
    expect(input.attrs.get('[id]')).toBe("'x-' + i");
    expect(input.parent).toBe(label);
    expect(label.text).toContain('Name');
  });

  it('reads attribute values that contain > and newlines', () => {
    const [button] = parseTemplate(`<button type="button" [disabled]="count > 3"
      (click)="go()">Go</button><p>after</p>`);
    expect(button.attrs.get('[disabled]')).toBe('count > 3');
    expect(button.text).toBe('Go');
  });

  it('skips comments and void elements', () => {
    const roots = parseTemplate('<!-- <button>x</button> --><br><img src="a.png" alt=""><p>x</p>');
    expect(roots.map((r) => r.name)).toEqual(['br', 'img', 'p']);
  });
});

describe('auditTemplate', () => {
  it('documents every rule it can report', () => {
    expect(Object.keys(A11Y_RULES).length).toBe(12);
  });

  it('accepts labelled fields in every supported form', () => {
    const source = `
      <label>Name <input name="name" /></label>
      <label for="email">Email</label><input id="email" type="email" />
      <label [for]="'n-' + k">Notes</label><textarea [id]="'n-' + k"></textarea>
      <select aria-label="Stage"><option>a</option></select>
      <span id="lbl">Zone</span><select aria-labelledby="lbl"></select>
      <input type="hidden" name="token" />
      <input type="submit" value="Send" />`;
    expect(rules(source)).toEqual([]);
  });

  it('reports fields without a label', () => {
    expect(rules('<p>Name</p><input name="name" />')).toEqual(['control-label']);
    expect(rules('<select (change)="x($event)"></select>')).toEqual(['control-label']);
    expect(rules('<label for="other">Other</label><input id="mine" /><span id="other"></span>')).toEqual([
      'control-label',
    ]);
  });

  it('requires aria-describedby next to aria-invalid', () => {
    expect(rules('<label>A <input [attr.aria-invalid]="bad" /></label>')).toEqual(['invalid-without-description']);
    expect(
      rules('<label>A <input [attr.aria-invalid]="bad" aria-describedby="a-error" /></label><p id="a-error">!</p>'),
    ).toEqual([]);
  });

  it('checks static id references', () => {
    expect(rules('<label>A <input aria-describedby="hint missing" /></label><p id="hint">h</p>')).toEqual([
      'reference-target',
    ]);
    // Bound references are computed at runtime and are not checked.
    expect(rules(`<label>A <input [attr.aria-describedby]="'e-' + k" /></label>`)).toEqual([]);
  });

  it('reports duplicate static ids', () => {
    expect(rules('<p id="a">1</p><p id="a">2</p>')).toEqual(['duplicate-id']);
  });

  it('requires button type and name', () => {
    expect(rules('<button>Save</button>')).toEqual(['button-type']);
    expect(rules('<button type="button"></button>')).toEqual(['button-name']);
    expect(rules('<button type="button">@if (x) { }</button>')).toEqual(['button-name']);
    expect(rules('<button type="button" aria-label="Close">×</button>')).toEqual([]);
    expect(rules('<button type="submit">{{ label }}</button>')).toEqual([]);
  });

  it('requires a link target', () => {
    expect(rules('<a (click)="go()">Go</a>')).toEqual(['link-target']);
    expect(rules('<a [routerLink]="[\'/x\']">X</a><a routerLink="/y">Y</a><a href="#c">C</a>')).toEqual([]);
  });

  it('requires image alt text', () => {
    expect(rules('<img src="a.png">')).toEqual(['img-alt']);
    expect(rules('<img src="a.png" alt="">')).toEqual([]);
  });

  it('refuses positive tabindex but allows 0 and -1', () => {
    expect(rules('<div tabindex="2" role="region" aria-label="r">x</div>')).toEqual(['positive-tabindex']);
    expect(rules('<main tabindex="-1">x</main><div tabindex="0" role="region">y</div>')).toEqual([]);
  });

  it('refuses click handlers on non-interactive elements', () => {
    expect(rules('<div (click)="open()">Open</div>')).toEqual(['click-not-interactive']);
    expect(rules('<li (click)="open()" role="button">Open</li>')).toEqual(['click-not-interactive']);
    expect(rules('<div (click)="open()" role="button" tabindex="0">Open</div>')).toEqual([]);
  });

  it('checks heading order and the page h1', () => {
    expect(rules('<h1>A</h1><h3>B</h3>')).toEqual(['heading-order']);
    expect(rules('<h1>A</h1><h2>B</h2><h3>C</h3><h2>D</h2>')).toEqual([]);
    expect(rules('<h2>A</h2>', true)).toEqual(['heading-order']);
    expect(rules('<h2>Intro</h2><h1>Title</h1>', true)).toEqual(['heading-order']);
    expect(rules('<h1>Title</h1>', true)).toEqual([]);
    // Components that are not pages may start at any level.
    expect(rules('<h2>Panel</h2>')).toEqual([]);
  });

  it('requires a named group for repeated radios and checkboxes', () => {
    const loose = `<div>@for (o of options; track o) {<label><input type="radio" name="r" /> {{ o }}</label>}</div>`;
    expect(rules(`<form>${loose}</form>`)).toEqual(['radio-group-name']);
    expect(rules(`<form><fieldset><legend>Pick</legend>${loose}</fieldset></form>`)).toEqual([]);
    expect(rules(`<form><div role="radiogroup" aria-label="Pick">${loose}</div></form>`)).toEqual([]);
    // A single consent checkbox is not a group.
    expect(rules('<form><label><input type="checkbox" name="c" /> I agree</label></form>')).toEqual([]);
  });

  it('reports issues in line order with the offending line', () => {
    const issues = auditTemplate('<h1>T</h1>\n<button>A</button>\n<img src="x">');
    expect(issues.map((i) => [i.line, i.rule])).toEqual([
      [2, 'button-type'],
      [3, 'img-alt'],
    ]);
  });
});
