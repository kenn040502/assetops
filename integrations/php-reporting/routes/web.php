<?php

use App\Http\Controllers\ReportController;
use Illuminate\Support\Facades\Route;

// Read-only: there are only GET routes, and the API token's scopes allow nothing else upstream.
Route::get('/', [ReportController::class, 'index'])->name('reports.index');
Route::get('/work-orders.csv', [ReportController::class, 'csv'])->name('reports.csv');
