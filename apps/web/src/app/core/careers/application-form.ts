import { ApplicationRequest } from './careers.models';

/** Raw values of the public application form. */
export interface ApplicationFormValue {
  fullName: string;
  email: string;
  phone: string;
  coverLetter: string;
  privacyConsent: boolean;
  /** Optional resume; sent as the multipart `resume` part. */
  resume: File | null;
}

export type ApplicationFieldErrors = Partial<Record<keyof ApplicationFormValue, string>>;

export const EMPTY_APPLICATION: ApplicationFormValue = {
  fullName: '',
  email: '',
  phone: '',
  coverLetter: '',
  privacyConsent: false,
  resume: null,
};

/** Same limits as ResumeValidator on the server, which also checks the file's content. */
export const RESUME_MAX_BYTES = 5 * 1024 * 1024;
export const RESUME_EXTENSIONS = ['pdf', 'docx', 'txt'] as const;
/** For the file input's `accept` attribute. */
export const RESUME_ACCEPT =
  '.pdf,.docx,.txt,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document,text/plain';
const RESUME_TOO_LARGE = 'The file must be at most 5 MB.';

// Same rules as ApplicationRequest on the server.
const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const PHONE = /^[0-9+()\-. ]*$/;
const CONTROL = /[\u0000-\u001f\u007f]/;

/**
 * Checks the form the same way the API does. The API stays the authority:
 * its 422 field list is mapped back with {@link applicationErrorsFromApi}.
 */
export function validateApplicationForm(value: ApplicationFormValue): ApplicationFieldErrors {
  const errors: ApplicationFieldErrors = {};
  const name = value.fullName.trim();
  if (!name) {
    errors.fullName = 'Enter your full name.';
  } else if (name.length > 120) {
    errors.fullName = 'Use at most 120 characters.';
  } else if (CONTROL.test(name)) {
    errors.fullName = 'Remove line breaks and special characters.';
  }
  const email = value.email.trim();
  if (!email) {
    errors.email = 'Enter your email address.';
  } else if (email.length > 254 || !EMAIL.test(email)) {
    errors.email = 'Enter an email address like name@example.org.';
  }
  const phone = value.phone.trim();
  if (phone.length > 40) {
    errors.phone = 'Use at most 40 characters.';
  } else if (!PHONE.test(phone)) {
    errors.phone = 'Use digits, spaces and + ( ) - . only.';
  }
  if (value.coverLetter.length > 4000) {
    errors.coverLetter = 'Use at most 4000 characters.';
  }
  if (!value.privacyConsent) {
    errors.privacyConsent = 'Agree to the privacy notice to apply.';
  }
  const resume = validateResumeFile(value.resume);
  if (resume) {
    errors.resume = resume;
  }
  return errors;
}

/** Name and size checks for the chosen resume; `null` when it is fine or no file is chosen. */
export function validateResumeFile(file: Pick<File, 'name' | 'size'> | null): string | null {
  if (!file) {
    return null;
  }
  const dot = file.name.lastIndexOf('.');
  const extension = dot > 0 ? file.name.slice(dot + 1).toLowerCase() : '';
  if (!(RESUME_EXTENSIONS as readonly string[]).includes(extension)) {
    return 'Choose a PDF, Word (.docx) or plain text (.txt) file.';
  }
  if (file.size === 0) {
    return 'The file is empty.';
  }
  if (file.size > RESUME_MAX_BYTES) {
    return RESUME_TOO_LARGE;
  }
  return null;
}

/** Error shown when the server refuses the upload before reading it (413). */
export const RESUME_TOO_LARGE_MESSAGE = RESUME_TOO_LARGE;

/** File size for people: "830 KB", "1.4 MB". */
export function formatFileSize(bytes: number): string {
  if (bytes < 1024 * 1024) {
    return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

/** The request body for a valid form; call {@link validateApplicationForm} first. */
export function toApplicationRequest(value: ApplicationFormValue): ApplicationRequest {
  const phone = value.phone.trim();
  const coverLetter = value.coverLetter.trim();
  return {
    fullName: value.fullName.trim(),
    email: value.email.trim(),
    phone: phone || null,
    coverLetter: coverLetter || null,
    privacyConsent: value.privacyConsent,
  };
}

const FORM_FIELDS = new Set<string>(Object.keys(EMPTY_APPLICATION));

/** Maps the API's 422 `fields` list onto the form; unknown fields are returned separately. */
export function applicationErrorsFromApi(fields: { field: string; message: string }[]): {
  errors: ApplicationFieldErrors;
  other: string[];
} {
  const errors: ApplicationFieldErrors = {};
  const other: string[] = [];
  for (const { field, message } of fields) {
    if (field === 'resume') {
      // The API says e.g. "is not a valid PDF file" or "file name must be at most 255 characters".
      errors.resume ??= message.startsWith('file name') ? sentence(`The ${message}`) : sentence(`The file ${message}`);
    } else if (FORM_FIELDS.has(field)) {
      errors[field as keyof ApplicationFormValue] ??= sentence(message);
    } else {
      other.push(`${field} ${message}`);
    }
  }
  return { errors, other };
}

function sentence(message: string): string {
  const text = message.charAt(0).toUpperCase() + message.slice(1);
  return text.endsWith('.') ? text : `${text}.`;
}
