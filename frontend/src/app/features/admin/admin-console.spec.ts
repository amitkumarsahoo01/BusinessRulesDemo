import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { LlmAdminView, ProviderOption } from '../../core/models/admin.models';
import { AdminConsole } from './admin-console';

function provider(id: string, overrides: Partial<ProviderOption> = {}): ProviderOption {
  return {
    id,
    label: id === 'openai' ? 'OpenAI (or compatible)' : id === 'ollama' ? 'Ollama (self-hosted)' : 'Anthropic Claude',
    apiKeyConfigured: false,
    requiresApiKey: id !== 'ollama',
    apiKeySource: 'none',
    apiKeyHint: null,
    apiKeyUpdatedBy: null,
    apiKeyUpdatedAt: null,
    envKeyConfigured: false,
    apiKeyEnvVar: id === 'ollama' ? null : `${id.toUpperCase()}_API_KEY`,
    supportsBaseUrl: id !== 'anthropic',
    defaultBaseUrl: 'https://example.com',
    defaultModel: id === 'openai' ? 'gpt-4.1-mini' : id === 'ollama' ? 'llama3.1' : 'claude-sonnet-5-5',
    suggestedModels: [],
    ...overrides,
  };
}

function view(providers: ProviderOption[], keysPersisted = true): LlmAdminView {
  return {
    current: { provider: 'anthropic', model: 'claude-sonnet-5-5', baseUrl: null, updatedBy: null, updatedAt: null },
    providers,
    keysPersisted,
    history: [],
  };
}

describe('AdminConsole', () => {
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [AdminConsole],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.match('/api/ai/admin/llm/budget');
    httpMock.verify();
  });

  function render(v: LlmAdminView) {
    const fixture = TestBed.createComponent(AdminConsole);
    fixture.detectChanges();
    httpMock.expectOne('/api/ai/admin/llm').flush(v);
    fixture.detectChanges();
    return fixture;
  }

  function click(el: HTMLElement, text: string) {
    const button = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes(text));
    button!.click();
  }

  it('lets the admin switch to a provider with no key by entering their own', async () => {
    const fixture = render(view([
      provider('anthropic', { apiKeyConfigured: true, apiKeySource: 'environment', envKeyConfigured: true }),
      provider('openai'),
    ]));
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('✓ Server key');
    expect(el.textContent).toContain('✕ Needs your API key');

    click(el, 'OpenAI');
    fixture.detectChanges();
    await fixture.whenStable();
    const save = () => Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Save and apply'))!;
    const keyInput = el.querySelector('[data-testid=api-key]') as HTMLInputElement;
    expect(keyInput.type).toBe('password');
    expect(save().disabled).toBe(true);

    keyInput.value = '  sk-my-own-key-WXYZ ';
    keyInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(save().disabled).toBe(false);

    save().click();
    const req = httpMock.expectOne({ method: 'PUT', url: '/api/ai/admin/llm' });
    expect(req.request.body).toEqual({ provider: 'openai', model: 'gpt-4.1-mini', baseUrl: null, apiKey: 'sk-my-own-key-WXYZ' });
    const after = view([
      provider('anthropic', { apiKeyConfigured: true, apiKeySource: 'environment', envKeyConfigured: true }),
      provider('openai', { apiKeyConfigured: true, apiKeySource: 'console', apiKeyHint: '…WXYZ', apiKeyUpdatedBy: 'admin' }),
    ]);
    after.current = { provider: 'openai', model: 'gpt-4.1-mini', baseUrl: null, updatedBy: 'admin', updatedAt: null };
    req.flush(after);
    fixture.detectChanges();
    await fixture.whenStable();

    expect(el.textContent).toContain('using your API key');
    expect(el.textContent).toContain('✓ Your key …WXYZ');
    expect((el.querySelector('[data-testid=api-key]') as HTMLInputElement).value).toBe('');
  });

  it('keeps the saved key when the field is left empty, and can remove it', () => {
    const fixture = render(view([
      provider('anthropic', { apiKeyConfigured: true, apiKeySource: 'console', apiKeyHint: '…1234', apiKeyUpdatedBy: 'admin' }),
      provider('openai', { apiKeyConfigured: true, apiKeySource: 'console', apiKeyHint: '…abcd', apiKeyUpdatedBy: 'admin',
        envKeyConfigured: true }),
    ], false));
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('memory only');

    click(el, 'OpenAI');
    fixture.detectChanges();
    click(el, 'Test connection');
    const test = httpMock.expectOne({ method: 'POST', url: '/api/ai/admin/llm/test' });
    expect(test.request.body.apiKey).toBeNull();
    test.flush({ ok: true, latencyMs: 5, reply: 'OK', error: null });
    fixture.detectChanges();

    (el.querySelector('[data-testid=remove-key]') as HTMLButtonElement).click();
    const del = httpMock.expectOne({ method: 'DELETE', url: '/api/ai/admin/llm/keys/openai' });
    del.flush(view([
      provider('anthropic', { apiKeyConfigured: true, apiKeySource: 'console', apiKeyHint: '…1234' }),
      provider('openai', { apiKeyConfigured: true, apiKeySource: 'environment', envKeyConfigured: true }),
    ]));
    fixture.detectChanges();
    expect(el.textContent).toContain('The server key is used again');
    expect(el.textContent).toContain('Using the server key');
  });

  it('shows no key field for Ollama', () => {
    const fixture = render(view([provider('anthropic', { apiKeyConfigured: true, apiKeySource: 'environment' }), provider('ollama')]));
    const el = fixture.nativeElement as HTMLElement;
    click(el, 'Ollama');
    fixture.detectChanges();
    expect(el.querySelector('[data-testid=api-key]')).toBeNull();
    expect(el.textContent).toContain('No API key needed');
  });
});
