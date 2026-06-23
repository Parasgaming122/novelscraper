/**
 * NovelHall Custom Extractor
 *
 * Content uses <br> separators inside `#htmlContent` or `.entry-content`.
 * Some chapters may use <p> tags; this extractor handles both cases.
 * Similar to TimoTxt extractor but for NovelHall.
 */
(function() {
    'use strict';
    var utils = window.WtrExtractorUtils;

    window.__siteExtractor = function(opts) {
        var container = document.querySelector('#htmlContent') ||
            document.querySelector('.entry-content');
        if (!container) {
            return { paragraphs: utils.extractStandardParagraphs(opts), startIndex: 0 };
        }

        // Check if content has <p> tags
        var pCount = container.querySelectorAll('p').length;
        var paragraphs;

        if (pCount > 3) {
            // Standard <p> extraction
            paragraphs = utils.extractStandardParagraphs(opts);
        } else {
            // BR-split content — use preparation
            paragraphs = utils.prepareBrParagraphs(container, false);
        }

        var startIdx = utils.findScrollStartIndex(container, 'p, .wtr-line-segment');
        return { paragraphs: paragraphs, startIndex: startIdx };
    };
})();