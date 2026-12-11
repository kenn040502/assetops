<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Maintenance report · AssetOps</title>
    <style>
        :root { --text:#1f2933; --muted:#5f6b7a; --border:#dde2e8; --surface:#fff; --bg:#f4f6f8; --primary:#1f5fae; --red:#b42318; --red-bg:#fdecec; }
        * { box-sizing: border-box; }
        body { margin:0; font:15px/1.5 system-ui, -apple-system, "Segoe UI", sans-serif; color:var(--text); background:var(--bg); }
        main { max-width:1100px; margin:0 auto; padding:1.5rem; }
        h1 { margin:0 0 .25rem; font-size:1.5rem; }
        h2 { font-size:1rem; text-transform:uppercase; letter-spacing:.03em; color:var(--muted); margin:1.5rem 0 .5rem; }
        .muted { color:var(--muted); }
        .card { background:var(--surface); border:1px solid var(--border); border-radius:6px; padding:1rem 1.25rem; margin:1rem 0; }
        form.filters { display:flex; flex-wrap:wrap; gap:.75rem 1rem; align-items:flex-end; }
        label { display:block; font-weight:600; font-size:.85rem; margin-bottom:.2rem; }
        input, select { padding:.4rem .5rem; border:1px solid #c3cad3; border-radius:6px; font:inherit; background:#fff; }
        button, .btn { padding:.45rem 1rem; border-radius:6px; border:0; background:var(--primary); color:#fff; font:inherit; font-weight:600; text-decoration:none; cursor:pointer; }
        .tiles { list-style:none; padding:0; margin:0; display:grid; grid-template-columns:repeat(auto-fill, minmax(11rem, 1fr)); gap:.75rem; }
        .tile { background:var(--surface); border:1px solid var(--border); border-radius:6px; padding:.8rem 1rem; }
        .tile b { display:block; font-size:1.7rem; font-variant-numeric:tabular-nums; }
        .tile.alert b { color:var(--red); }
        .alert-box { background:var(--red-bg); color:var(--red); border:1px solid #f0c4c4; border-radius:6px; padding:.75rem 1rem; }
        .field-error { color:var(--red); font-size:.85rem; margin:.2rem 0 0; }
        footer { margin-top:2rem; font-size:.8rem; color:var(--muted); }
    </style>
</head>
<body>
<main>
    <h1>Maintenance report</h1>
    <p class="muted">Read-only figures from AssetOps through its REST API. This application has no database of its own.</p>

    <form class="card filters" method="get" action="{{ route('reports.index') }}">
        <div>
            <label for="site">Site</label>
            <select id="site" name="site">
                <option value="">All sites</option>
                @foreach ($sites as $site)
                    <option value="{{ $site['id'] }}" @selected(($filters['site'] ?? '') == $site['id'])>{{ $site['code'] }} · {{ $site['name'] }}</option>
                @endforeach
            </select>
            @if ($fieldErrors->has('site'))<p class="field-error">{{ $fieldErrors->first('site') }}</p>@endif
        </div>
        <div>
            <label for="from">From</label>
            <input id="from" type="date" name="from" value="{{ $filters['from'] ?? '' }}">
            @if ($fieldErrors->has('from'))<p class="field-error">{{ $fieldErrors->first('from') }}</p>@endif
        </div>
        <div>
            <label for="to">To</label>
            <input id="to" type="date" name="to" value="{{ $filters['to'] ?? '' }}">
            @if ($fieldErrors->has('to'))<p class="field-error">{{ $fieldErrors->first('to') }}</p>@endif
        </div>
        <div><button type="submit">Show</button></div>
    </form>

    @if ($problem)
        <p class="alert-box" role="alert">{{ $problem }}</p>
    @endif

    @if ($summary)
        <p class="muted">
            Business date {{ $summary['businessDate'] }}. Period {{ $summary['from'] }} to {{ $summary['to'] }}.
        </p>

        <h2>Now</h2>
        <ul class="tiles">
            <li class="tile"><b>{{ $summary['activeAssets'] }}</b> active assets</li>
            <li class="tile @if ($summary['outOfServiceAssets'] > 0) alert @endif"><b>{{ $summary['outOfServiceAssets'] }}</b> out of service</li>
            <li class="tile"><b>{{ $summary['outstandingOrders'] }}</b> outstanding work orders</li>
            <li class="tile @if ($summary['overdueOrders'] > 0) alert @endif"><b>{{ $summary['overdueOrders'] }}</b> overdue</li>
            <li class="tile"><b>{{ $summary['awaitingVerification'] }}</b> awaiting verification</li>
            <li class="tile @if ($summary['failuresAwaitingCorrection'] > 0) alert @endif"><b>{{ $summary['failuresAwaitingCorrection'] }}</b> failed inspections without a corrective order</li>
            <li class="tile"><b>{{ $summary['upcomingMaintenance'] }}</b> plans due in {{ $summary['upcomingDays'] }} days</li>
        </ul>

        <h2>Outstanding orders by status</h2>
        <ul class="tiles">
            <li class="tile"><b>{{ $summary['openOrders'] }}</b> open</li>
            <li class="tile"><b>{{ $summary['assignedOrders'] }}</b> assigned</li>
            <li class="tile"><b>{{ $summary['inProgressOrders'] }}</b> in progress</li>
        </ul>

        <h2>In the period</h2>
        <ul class="tiles">
            <li class="tile"><b>{{ $summary['ordersCreatedInPeriod'] }}</b> orders created</li>
            <li class="tile"><b>{{ $summary['ordersCompletedInPeriod'] }}</b> orders completed</li>
            <li class="tile"><b>{{ $summary['failedInspectionsInPeriod'] }}</b> failed inspections</li>
        </ul>

        <h2>Export</h2>
        <form class="card filters" method="get" action="{{ route('reports.csv') }}">
            <input type="hidden" name="site" value="{{ $filters['site'] ?? '' }}">
            <input type="hidden" name="from" value="{{ $summary['from'] }}">
            <input type="hidden" name="to" value="{{ $summary['to'] }}">
            <div>
                <label for="status">Status</label>
                <select id="status" name="status">
                    <option value="">Any</option>
                    @foreach ($statuses as $status)
                        <option value="{{ $status }}">{{ ucfirst(strtolower(str_replace('_', ' ', $status))) }}</option>
                    @endforeach
                </select>
            </div>
            <div>
                <label for="dateField">Period applies to</label>
                <select id="dateField" name="dateField">
                    @foreach ($dateFields as $value => $label)
                        <option value="{{ $value }}">{{ $label }}</option>
                    @endforeach
                </select>
            </div>
            <div><button type="submit">Download work orders CSV</button></div>
        </form>
    @endif

    <footer>AssetOps reporting client · Laravel {{ app()->version() }} · data from {{ config('assetops.base_url') }}</footer>
</main>
</body>
</html>
