/*
 * Dashboard daily trend: draws a D3 line chart from the table the server rendered (#trend-data).
 *
 * Progressive enhancement (ADR-10, ADR-40): the table is the source of truth. Without JavaScript,
 * or if D3 fails to load, the table simply stays open and nothing is lost. The script makes no
 * requests, adds no inline styles and evaluates no strings, so it runs under the strict CSP.
 */
(function () {
    'use strict';

    var table = document.getElementById('trend-data');
    var wrap = document.getElementById('trend-chart-wrap');
    var host = document.getElementById('trend-chart');
    if (!table || !wrap || !host || typeof d3 === 'undefined') {
        return;
    }

    var parseDate = d3.utcParse('%Y-%m-%d');
    var rows = Array.prototype.map.call(table.tBodies[0].rows, function (tr) {
        return {
            date: parseDate(tr.dataset.date),
            created: Number(tr.dataset.created),
            completed: Number(tr.dataset.completed)
        };
    }).filter(function (d) {
        return d.date !== null && Number.isFinite(d.created) && Number.isFinite(d.completed);
    });
    if (rows.length < 2) {
        return; // a single day reads better as the table
    }

    var series = [
        {key: 'created', label: 'created', css: 'trend-created'},
        {key: 'completed', label: 'completed', css: 'trend-completed'}
    ];
    var longDate = d3.utcFormat('%-d %b %Y');
    var shortDate = d3.utcFormat('%-d %b');
    var totals = series.map(function (s) {
        return d3.sum(rows, function (d) { return d[s.key]; }) + ' ' + s.label;
    });
    var description = 'Line chart of work orders per day from ' + longDate(rows[0].date) + ' to '
        + longDate(rows[rows.length - 1].date) + ': ' + totals.join(', ')
        + '. The daily figures are in the table below.';
    var showDots = rows.length <= 62;

    wrap.hidden = false;
    var details = table.closest('details');
    if (details) {
        details.open = false;
    }

    var lastWidth = 0;

    function draw() {
        var width = Math.floor(host.clientWidth);
        if (width === 0 || width === lastWidth) {
            return;
        }
        lastWidth = width;
        var height = 240;
        var margin = {top: 12, right: 16, bottom: 28, left: 40};

        var x = d3.scaleUtc()
            .domain(d3.extent(rows, function (d) { return d.date; }))
            .range([margin.left, width - margin.right]);
        var max = d3.max(rows, function (d) { return Math.max(d.created, d.completed); });
        var y = d3.scaleLinear()
            .domain([0, Math.max(1, max)]).nice()
            .range([height - margin.bottom, margin.top]);
        var yTicks = y.ticks(5).filter(Number.isInteger); // counts are whole numbers
        // Whole days only: left to itself, a short UTC scale would add 12-hour ticks with repeated labels.
        var dayStep = Math.max(1, Math.ceil(rows.length / Math.max(2, Math.floor(width / 90))));

        d3.select(host).selectAll('*').remove();
        var svg = d3.select(host).append('svg')
            .attr('viewBox', '0 0 ' + width + ' ' + height)
            .attr('width', width)
            .attr('height', height)
            .attr('role', 'img')
            .attr('aria-label', description);

        svg.append('g')
            .attr('class', 'trend-grid')
            .selectAll('line')
            .data(yTicks)
            .join('line')
            .attr('x1', margin.left).attr('x2', width - margin.right)
            .attr('y1', function (t) { return y(t); }).attr('y2', function (t) { return y(t); });

        svg.append('g')
            .attr('class', 'trend-axis')
            .attr('transform', 'translate(0,' + (height - margin.bottom) + ')')
            .call(d3.axisBottom(x)
                .ticks(d3.utcDay.every(dayStep))
                .tickFormat(shortDate)
                .tickSizeOuter(0));
        svg.append('g')
            .attr('class', 'trend-axis')
            .attr('transform', 'translate(' + margin.left + ',0)')
            .call(d3.axisLeft(y).tickValues(yTicks).tickFormat(d3.format('d')).tickSizeOuter(0));

        series.forEach(function (s) {
            var line = d3.line()
                .x(function (d) { return x(d.date); })
                .y(function (d) { return y(d[s.key]); });
            svg.append('path')
                .datum(rows)
                .attr('class', 'trend-line ' + s.css)
                .attr('d', line);
            if (showDots) {
                svg.append('g')
                    .attr('class', 'trend-dots ' + s.css)
                    .selectAll('circle')
                    .data(rows)
                    .join('circle')
                    .attr('cx', function (d) { return x(d.date); })
                    .attr('cy', function (d) { return y(d[s.key]); })
                    .attr('r', 3)
                    .append('title')
                    .text(function (d) { return longDate(d.date) + ': ' + d[s.key] + ' ' + s.label; });
            }
        });
    }

    draw();
    if (typeof ResizeObserver !== 'undefined') {
        new ResizeObserver(draw).observe(host);
    }
}());
