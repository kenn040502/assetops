<?php

namespace Tests\Feature;

use Illuminate\Http\Client\ConnectionException;
use Illuminate\Http\Client\Request;
use Illuminate\Support\Facades\Http;
use Tests\TestCase;

class ReportPageTest extends TestCase
{
    private const TOKEN = 'aop_TESTTOKENTESTTOKENTESTTOKENTESTTOKENTEST123';

    private const BASE = 'http://assetops.test/assetops';

    protected function setUp(): void
    {
        parent::setUp();
        config([
            'assetops.base_url' => self::BASE,
            'assetops.token' => self::TOKEN,
            'assetops.retries' => 2,
            'assetops.basic_auth.user' => null,
            'assetops.basic_auth.password' => null,
        ]);
    }

    private static function summary(array $overrides = []): array
    {
        return array_merge([
            'businessDate' => '2026-12-11', 'from' => '2026-11-12', 'to' => '2026-12-11', 'upcomingDays' => 30,
            'activeAssets' => 12, 'outOfServiceAssets' => 1, 'openOrders' => 3, 'assignedOrders' => 2,
            'inProgressOrders' => 1, 'outstandingOrders' => 6, 'overdueOrders' => 2, 'awaitingVerification' => 1,
            'ordersCreatedInPeriod' => 9, 'ordersCompletedInPeriod' => 4, 'upcomingMaintenance' => 5,
            'failedInspectionsInPeriod' => 2, 'failuresAwaitingCorrection' => 1,
        ], $overrides);
    }

    private function fakeApi(array $summary = []): void
    {
        Http::fake([
            self::BASE.'/api/v1/sites' => Http::response([
                ['id' => 1, 'code' => 'NBK', 'name' => 'Northbank <Plant>'],
                ['id' => 2, 'code' => 'RSP', 'name' => 'Riverside Pump Station'],
            ]),
            self::BASE.'/api/v1/reports/summary*' => Http::response(self::summary($summary)),
        ]);
    }

    public function test_report_shows_the_figures_from_the_api(): void
    {
        $this->fakeApi();

        $this->get('/')
            ->assertOk()
            ->assertSeeInOrder(['12', 'active assets', '2', 'overdue', '9', 'orders created'])
            ->assertSee('Northbank &lt;Plant&gt;', false)   // API text is escaped, never trusted as HTML
            ->assertDontSee(self::TOKEN);

        Http::assertSent(fn (Request $r) => $r->hasHeader('Authorization', 'Bearer '.self::TOKEN)
            && $r->hasHeader('Accept', 'application/json'));
    }

    public function test_filters_are_passed_to_the_api(): void
    {
        $this->fakeApi();

        $this->get('/?site=2&from=2026-10-01&to=2026-10-31')->assertOk();

        Http::assertSent(fn (Request $r) => str_starts_with($r->url(), self::BASE.'/api/v1/reports/summary?')
            && $r['siteId'] == 2 && $r['from'] === '2026-10-01' && $r['to'] === '2026-10-31');
    }

    public function test_the_client_only_ever_reads(): void
    {
        Http::fake([
            self::BASE.'/api/v1/sites' => Http::response([]),
            self::BASE.'/api/v1/reports/summary*' => Http::response(self::summary()),
            self::BASE.'/api/v1/reports/work-orders.csv*' => Http::response('a,b', 200, ['Content-Type' => 'text/csv']),
        ]);
        $this->get('/?site=1')->assertOk();
        $this->get('/work-orders.csv')->assertOk();

        Http::assertSentCount(3);
        Http::assertNotSent(fn (Request $r) => $r->method() !== 'GET');
        $this->post('/')->assertStatus(405);
    }

    public function test_invalid_filters_are_rejected_before_calling_the_api(): void
    {
        Http::fake();

        $this->get('/?site=abc&from=2026-13-01&to=yesterday')
            ->assertStatus(422)
            ->assertSee('The site field must be an integer.');
        $this->get('/?from=2026-12-10&to=2026-12-01')->assertStatus(422);
        $this->get('/work-orders.csv?status=DELETED')->assertStatus(422);

        Http::assertNothingSent();
    }

    public function test_a_refused_token_is_explained_without_revealing_it(): void
    {
        Http::fake(['*' => Http::response(['status' => 401, 'detail' => 'nope'], 401)]);

        $this->get('/')
            ->assertStatus(502)
            ->assertSee('AssetOps refused the API token')
            ->assertDontSee(self::TOKEN);
        Http::assertSentCount(1); // a 401 is not retried
    }

    public function test_a_token_without_the_scopes_is_explained(): void
    {
        Http::fake(['*' => Http::response(['status' => 403], 403)]);

        $this->get('/')->assertStatus(502)->assertSee('reports:read and assets:read');
    }

    public function test_a_missing_token_is_a_configuration_error(): void
    {
        config(['assetops.token' => '']);
        Http::fake();

        $this->get('/')->assertStatus(500)->assertSee('ASSETOPS_API_TOKEN');
        Http::assertNothingSent();
    }

    public function test_transient_failures_are_retried(): void
    {
        Http::fake([
            self::BASE.'/api/v1/sites' => Http::sequence()
                ->push(null, 503)
                ->push([['id' => 1, 'code' => 'NBK', 'name' => 'Northbank']]),
            self::BASE.'/api/v1/reports/summary*' => Http::response(self::summary()),
        ]);

        $this->get('/')->assertOk()->assertSee('active assets');
        Http::assertSentCount(3);
    }

    public function test_an_unreachable_api_gives_a_clear_503(): void
    {
        Http::fake(fn () => throw new ConnectionException('Connection refused'));

        $this->get('/')
            ->assertStatus(503)
            ->assertSee('AssetOps cannot be reached');
    }

    public function test_upstream_validation_problems_are_shown(): void
    {
        Http::fake([
            self::BASE.'/api/v1/sites' => Http::response([]),
            self::BASE.'/api/v1/reports/summary*' => Http::response(
                ['status' => 400, 'detail' => 'Invalid request', 'errors' => ['to' => 'must not be before from']], 400),
        ]);

        $this->get('/')->assertStatus(422)->assertSee('Invalid request (to: must not be before from)');
    }

    public function test_csv_export_is_passed_through_as_a_download(): void
    {
        Http::fake([self::BASE.'/api/v1/reports/work-orders.csv*' => Http::response(
            "id,asset\r\n1,'=cmd\r\n", 200, ['Content-Type' => 'text/csv'])]);

        $response = $this->get('/work-orders.csv?status=OPEN&site=1&from=2026-12-01&to=2026-12-11&dateField=CREATED')
            ->assertOk()
            ->assertHeader('Content-Type', 'text/csv; charset=UTF-8')
            ->assertHeader('Cache-Control', 'no-store, private');
        $this->assertStringContainsString('attachment; filename="work-orders-', $response->headers->get('Content-Disposition'));
        $this->assertSame("id,asset\r\n1,'=cmd\r\n", $response->getContent());

        Http::assertSent(fn (Request $r) => $r['status'] === 'OPEN' && $r['siteId'] == 1
            && $r['dateField'] === 'CREATED' && $r->hasHeader('Accept', 'text/csv'));
    }

    public function test_basic_auth_protects_every_page_when_configured(): void
    {
        config(['assetops.basic_auth.user' => 'viewer', 'assetops.basic_auth.password' => 'correct horse']);
        $this->fakeApi();

        $this->get('/')->assertStatus(401)->assertHeader('WWW-Authenticate');
        $this->get('/work-orders.csv')->assertStatus(401);
        $this->withHeader('Authorization', 'Basic '.base64_encode('viewer:wrong'))->get('/')->assertStatus(401);
        Http::assertNothingSent();

        $this->withHeader('Authorization', 'Basic '.base64_encode('viewer:correct horse'))->get('/')->assertOk();
    }
}
