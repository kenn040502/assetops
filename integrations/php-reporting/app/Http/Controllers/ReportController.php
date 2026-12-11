<?php

namespace App\Http\Controllers;

use App\Services\AssetOpsClient;
use App\Services\AssetOpsException;
use Illuminate\Http\Request;
use Illuminate\Http\Response;
use Illuminate\Support\Facades\Validator;
use Illuminate\Validation\Rule;

/**
 * The reporting pages. Filters are validated here first, so obviously bad input never reaches
 * AssetOps; AssetOps validates again and remains the authority.
 */
class ReportController extends Controller
{
    public const STATUSES = ['OPEN', 'ASSIGNED', 'IN_PROGRESS', 'COMPLETED', 'VERIFIED', 'CANCELLED'];

    public const DATE_FIELDS = ['DUE' => 'Due date', 'CREATED' => 'Created', 'COMPLETED' => 'Completed'];

    public function __construct(private readonly AssetOpsClient $assetOps) {}

    public function index(Request $request): Response
    {
        $validator = Validator::make($request->query(), [
            'site' => ['nullable', 'integer', 'min:1'],
            'from' => ['nullable', 'date_format:Y-m-d'],
            'to' => ['nullable', 'date_format:Y-m-d', 'after_or_equal:from'],
        ]);
        $filters = $request->only(['site', 'from', 'to']);
        $view = ['filters' => $filters, 'fieldErrors' => $validator->errors(), 'sites' => [], 'summary' => null,
            'problem' => null, 'statuses' => self::STATUSES, 'dateFields' => self::DATE_FIELDS];
        if ($validator->fails()) {
            return response()->view('reports.index', $view, 422);
        }

        try {
            $view['sites'] = $this->assetOps->sites();
            $view['summary'] = $this->assetOps->summary(
                isset($filters['site']) ? (int) $filters['site'] : null, $filters['from'] ?? null, $filters['to'] ?? null);
        } catch (AssetOpsException $e) {
            $view['problem'] = $e->getMessage();

            return response()->view('reports.index', $view, $e->httpStatus());
        }

        return response()->view('reports.index', $view);
    }

    public function csv(Request $request): Response
    {
        $validator = Validator::make($request->query(), [
            'status' => ['nullable', Rule::in(self::STATUSES)],
            'site' => ['nullable', 'integer', 'min:1'],
            'from' => ['nullable', 'date_format:Y-m-d'],
            'to' => ['nullable', 'date_format:Y-m-d', 'after_or_equal:from'],
            'dateField' => ['nullable', Rule::in(array_keys(self::DATE_FIELDS))],
        ]);
        if ($validator->fails()) {
            return response($validator->errors()->first(), 422, ['Content-Type' => 'text/plain; charset=UTF-8']);
        }

        $filters = array_filter([
            'status' => $request->query('status'),
            'siteId' => $request->query('site'),
            'from' => $request->query('from'),
            'to' => $request->query('to'),
            'dateField' => $request->query('dateField'),
        ], fn ($value) => $value !== null && $value !== '');

        try {
            $csv = $this->assetOps->workOrdersCsv($filters);
        } catch (AssetOpsException $e) {
            return response($e->getMessage(), $e->httpStatus(), ['Content-Type' => 'text/plain; charset=UTF-8']);
        }

        return response($csv, 200, [
            'Content-Type' => 'text/csv; charset=UTF-8',
            'Content-Disposition' => 'attachment; filename="work-orders-'.now()->format('Y-m-d').'.csv"',
            'Cache-Control' => 'no-store',
            'X-Content-Type-Options' => 'nosniff',
        ]);
    }
}
