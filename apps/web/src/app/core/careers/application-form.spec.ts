import { describe, expect, it } from 'vitest';

import {
  ApplicationFormValue,
  EMPTY_APPLICATION,
  RESUME_MAX_BYTES,
  applicationErrorsFromApi,
  formatFileSize,
  toApplicationRequest,
  validateApplicationForm,
  validateResumeFile,
} from './application-form';

const VALID: ApplicationFormValue = {
  fullName: '  Ada Example ',
  email: ' ada@example.org ',
  phone: '',
  coverLetter: '',
  privacyConsent: true,
  resume: null,
};

describe('validateApplicationForm', () => {
  it('accepts name, email and consent alone', () => {
    expect(validateApplicationForm(VALID)).toEqual({});
  });

  it('requires name, email and consent', () => {
    expect(Object.keys(validateApplicationForm(EMPTY_APPLICATION)).sort()).toEqual([
      'email',
      'fullName',
      'privacyConsent',
    ]);
  });

  it.each([['ada'], ['ada@example'], ['a da@example.org'], ['ada@@example.org'], [`${'a'.repeat(250)}@x.org`]])(
    'rejects email %s',
    (email) => {
      expect(validateApplicationForm({ ...VALID, email }).email).toBeDefined();
    },
  );

  it('rejects control characters in the name', () => {
    expect(validateApplicationForm({ ...VALID, fullName: 'Ada\nExample' }).fullName).toMatch(/line breaks/);
  });

  it('checks phone characters and length', () => {
    expect(validateApplicationForm({ ...VALID, phone: '+34 (600) 000-000' })).toEqual({});
    expect(validateApplicationForm({ ...VALID, phone: 'call me' }).phone).toBeDefined();
    expect(validateApplicationForm({ ...VALID, phone: '1'.repeat(41) }).phone).toMatch(/40/);
  });

  it('enforces the API length limits', () => {
    const errors = validateApplicationForm({ ...VALID, fullName: 'x'.repeat(121), coverLetter: 'y'.repeat(4001) });
    expect(errors.fullName).toMatch(/120/);
    expect(errors.coverLetter).toMatch(/4000/);
  });

  // Same boundaries as ApplicationRequestValidationTest on the server.
  it('accepts every field exactly at the API limit', () => {
    const at254 = `${'a'.repeat(64)}@${'b'.repeat(185)}.org`;
    expect(at254).toHaveLength(254);
    expect(
      validateApplicationForm({
        ...VALID,
        fullName: 'x'.repeat(120),
        email: at254,
        phone: '1'.repeat(40),
        coverLetter: 'y'.repeat(4000),
      }),
    ).toEqual({});
    expect(validateApplicationForm({ ...VALID, email: `a${at254}` }).email).toBeDefined();
  });

  it.each([['ada@example.org'], [' Ada@Example.ORG '], ['ada+jobs@mail.example.co']])('accepts email %s', (email) => {
    expect(validateApplicationForm({ ...VALID, email })).toEqual({});
  });

  it.each([['@example.org'], ['ada@example.org, eve@example.org']])(
    'rejects an empty local part or a list: %s',
    (email) => {
      expect(validateApplicationForm({ ...VALID, email }).email).toBeDefined();
    },
  );

  it('accepts names in any script but no control characters', () => {
    expect(validateApplicationForm({ ...VALID, fullName: "Zoë Núñez-O'Brien 李小龍 Дарья" })).toEqual({});
    for (const fullName of ['Ada\rExample', 'Ada\u0000', 'Ada\u001b[31m', 'Ada\u007f']) {
      expect(validateApplicationForm({ ...VALID, fullName }).fullName).toBeDefined();
    }
  });

  it('allows line breaks in the cover letter only', () => {
    const coverLetter = 'Dear team,\n\nI build synthetic things.\r\n';
    expect(validateApplicationForm({ ...VALID, coverLetter })).toEqual({});
    expect(validateApplicationForm({ ...VALID, phone: '600\n000' }).phone).toBeDefined();
  });
});

describe('toApplicationRequest', () => {
  it('trims values and sends blanks as null', () => {
    expect(toApplicationRequest({ ...VALID, coverLetter: '  \n ' })).toEqual({
      fullName: 'Ada Example',
      email: 'ada@example.org',
      phone: null,
      coverLetter: null,
      privacyConsent: true,
    });
  });
});

describe('applicationErrorsFromApi', () => {
  it('maps known fields and keeps the first message per field', () => {
    const { errors, other } = applicationErrorsFromApi([
      { field: 'email', message: 'must be a valid email address' },
      { field: 'email', message: 'size must be between 0 and 254' },
      { field: 'privacyConsent', message: 'must be accepted to apply' },
      { field: 'source', message: 'is not supported' },
    ]);
    expect(errors).toEqual({ email: 'Must be a valid email address.', privacyConsent: 'Must be accepted to apply.' });
    expect(other).toEqual(['source is not supported']);
  });

  it('phrases resume messages about the file', () => {
    expect(applicationErrorsFromApi([{ field: 'resume', message: 'is not a valid PDF file' }]).errors).toEqual({
      resume: 'The file is not a valid PDF file.',
    });
    expect(applicationErrorsFromApi([{ field: 'resume', message: 'must not contain macros' }]).errors.resume).toBe(
      'The file must not contain macros.',
    );
    expect(
      applicationErrorsFromApi([{ field: 'resume', message: 'file name must be at most 255 characters' }]).errors
        .resume,
    ).toBe('The file name must be at most 255 characters.');
  });
});

describe('validateResumeFile', () => {
  const file = (name: string, size: number) => ({ name, size });

  it('accepts no file and PDF, Word and text files up to 5 MB', () => {
    expect(validateResumeFile(null)).toBeNull();
    expect(validateResumeFile(file('cv.pdf', 1))).toBeNull();
    expect(validateResumeFile(file('My CV.DOCX', 2048))).toBeNull();
    expect(validateResumeFile(file('cv.txt', RESUME_MAX_BYTES))).toBeNull();
  });

  it.each([['cv.doc'], ['cv.exe'], ['cv.pdf.exe'], ['cv'], ['.pdf'], ['cv.svg']])('rejects %s', (name) => {
    expect(validateResumeFile(file(name, 10))).toMatch(/PDF, Word/);
  });

  it('rejects empty and oversized files', () => {
    expect(validateResumeFile(file('cv.pdf', 0))).toBe('The file is empty.');
    expect(validateResumeFile(file('cv.pdf', RESUME_MAX_BYTES + 1))).toBe('The file must be at most 5 MB.');
  });

  it('is part of the form validation', () => {
    const resume = new File(['x'], 'cv.exe');
    expect(Object.keys(validateApplicationForm({ ...VALID, resume }))).toEqual(['resume']);
  });
});

describe('formatFileSize', () => {
  it('uses KB below 1 MB and one decimal above', () => {
    expect(formatFileSize(10)).toBe('1 KB');
    expect(formatFileSize(850_000)).toBe('830 KB');
    expect(formatFileSize(1.4 * 1024 * 1024)).toBe('1.4 MB');
  });
});
