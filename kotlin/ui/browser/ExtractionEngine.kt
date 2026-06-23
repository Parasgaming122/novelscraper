package com.paras.novelreaderkt.ui.browser

import android.content.Context
import android.webkit.WebView
import com.paras.novelreaderkt.WtrAudioControlBridge
import com.paras.novelreaderkt.WtrLogManager
import com.paras.novelreaderkt.sites.WebsiteSupportRegistry
import com.paras.novelreaderkt.sites.commons.CommonSelectors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

object ExtractionEngine {

    fun buildGeminiExtractionJs(
        containerSelectorStr: String,
        pSel: String,
        excludeClassesStr: String,
        requiresBrPrepVal: String
    ): String {
        return """
            (function() {
                let paragraphs = [];
                
                function isJunk(text) {
                    let t = text.toLowerCase().trim();
                    if (t.length < 5) return true;
                    const promoKeywords = ["join our discord", "join discord", "patreon", "support me", "support the author", "rate this", "please review", "please rate", "author's note", "author note", "recommend", "translator", "translation", "editor's note", "editor note", "friendly reminder", "温馨提示", "本章未完", "点击下一页", "继续阅读", "手机用户请浏览", "更多精彩内容", "投推荐票", "最新网址", "最新更新时间", "本章完", "（本章未完）", "返回封面", "加入书架", "上一章", "下一章", "目录"];
                    return promoKeywords.some(keyword => t.includes(keyword));
                }
                
                let containers = [];
                const containerSelector = "${containerSelectorStr.replace("\"", "\\\"")}";
                if (containerSelector) {
                    let rawContainers = Array.from(document.querySelectorAll(containerSelector));
                    containers = rawContainers.filter(c => !rawContainers.some(other => other !== c && other.contains(c)));
                }
                
                function prepareBrParagraphs(contentEl) {
                    if (!contentEl) return;
                    if (contentEl.querySelector('.wtr-line-segment') || contentEl.querySelector('.wtr-focus-highlight')) return;
                    
                    const isTwkan = window.location.hostname.includes("twkan") || window.location.hostname.includes("ttkan") || window.location.href.includes("twkan") || window.location.href.includes("ttkan");
                    if (isTwkan) {
                        contentEl.querySelectorAll("div.txtad, div.txtcenter, div.ad, script, noscript, iframe, ins, .ad-placement, #ad-container").forEach(el => el.remove());
                        let paragraphs = [];
                        let currentPart = [];
                        
                        function flushPart() {
                            if (currentPart.length > 0) {
                                let joined = currentPart.join(" ").trim();
                                joined = joined.replace(/^[\u2003\u3000\t ]+/g, "").trim();
                                if (joined.length > 5) {
                                    paragraphs.push(joined);
                                }
                                currentPart = [];
                            }
                        }
                        
                        let children = Array.from(contentEl.childNodes);
                        children.forEach(node => {
                            if (node.nodeType === 3) {
                                let txt = node.textContent.trim();
                                if (txt) currentPart.push(txt);
                            } else if (node.nodeType === 1) {
                                let tagName = node.tagName.toLowerCase();
                                if (tagName === 'br') {
                                    flushPart();
                                } else if (tagName === 'font' || tagName === 'span' || tagName === 'b' || tagName === 'i' || tagName === 'strong' || tagName === 'em') {
                                    let txt = node.innerText || node.textContent;
                                    txt = txt.trim();
                                    if (txt) currentPart.push(txt);
                                } else {
                                    flushPart();
                                    let txt = node.innerText || node.textContent;
                                    txt = txt.trim();
                                    if (txt.length > 5) {
                                        paragraphs.push(txt);
                                    }
                                }
                            }
                        });
                        flushPart();
                        
                        let newHtml = "";
                        paragraphs.forEach(pText => {
                            newHtml += '<span class="wtr-line-segment">' + pText + '</span><br><br>';
                        });
                        contentEl.innerHTML = newHtml;
                        return;
                    }
                    
                    let pTags = contentEl.querySelectorAll('p');
                    if (pTags.length > 5) return; 
                    
                    let html = contentEl.innerHTML;
                    let parts = html.split(/<br\s*\/?>/i);
                    let newParts = parts.map(part => {
                        let trimmed = part.replace(/<[^>]+>/g, '').trim();
                        if (trimmed.length > 5) {
                            if (!part.trim().startsWith('<span class="wtr-line-segment"')) {
                                return '<span class="wtr-line-segment">' + part + '</span>';
                            }
                        }
                        return part;
                    });
                    contentEl.innerHTML = newParts.join('<br>');
                }
                
                if ($requiresBrPrepVal == "true" || $requiresBrPrepVal == true) {
                    containers.forEach(c => prepareBrParagraphs(c));
                }
                
                let pTags = [];
                if (containers.length > 0) {
                    containers.forEach(contentEl => {
                        let rawPTags = Array.from(contentEl.querySelectorAll("${pSel.replace("\"", "\\\"")}"));
                        let filtered = rawPTags.filter(p => !rawPTags.some(parent => parent !== p && parent.contains(p)));
                        pTags.push(...filtered);
                    });
                } else {
                    pTags = Array.from(document.querySelectorAll('p'));
                    if (pTags.length === 0) {
                        pTags = Array.from(document.querySelectorAll('div, span'));
                    }
                }
                
                const excludeClass = "${excludeClassesStr.replace("\"", "\\\"")}";
                pTags.forEach(p => {
                    if (excludeClass && p.closest(excludeClass)) return;
                    let text = p.innerText.trim();
                    if (text.length > 5 && !isJunk(text)) {
                        p.setAttribute('wtr-translation-id', paragraphs.length);
                        paragraphs.push(text);
                    }
                });
                return JSON.stringify(paragraphs);
            })();
        """.trimIndent()
    }

    fun buildFullExtractionJs(
        containerSelectorStrEscaped: String,
        pSelEscaped: String,
        excludeClassesStrEscaped: String,
        requiresBrPrepVal: String,
        siteJunkJson: String
    ): String {
        return """
            (function() {
                window.__wtrTextExtractor = function() {
                    try {
                        let host = window.location.hostname;
                        const isTwkan = host.includes("twkan") || host.includes("ttkan") || window.location.href.includes("twkan") || window.location.href.includes("ttkan");
                        if (isTwkan) {
                            let contentEl = document.querySelector('#txtcontent0') || document.querySelector('[id^="txtcontent"]') || document.querySelector('.txtcontent');
                            if (contentEl) {
                                // Ensure the contentEl is prepared into lines
                                prepareBrParagraphs(contentEl);
                                
                                let originalElements = Array.from(contentEl.querySelectorAll('p, span.wtr-line-segment') || []);
                                let paragraphs = [];
                                let elements = [];
                                
                                originalElements.forEach(el => {
                                    let txt = el.innerText || el.textContent;
                                    txt = txt.trim();
                                    let t = txt.toLowerCase();
                                    if (t.includes("twkan") || t.includes("ttkan")) return;
                                    if (txt.length > 3) {
                                        paragraphs.push(txt);
                                        elements.push(el);
                                    }
                                });
                                
                                // Remove old index markers and assign new sequential ones to active elements
                                document.querySelectorAll('[data-wtr-index]').forEach(oldEl => oldEl.removeAttribute('data-wtr-index'));
                                elements.forEach((el, index) => {
                                    el.setAttribute('data-wtr-index', index.toString());
                                });
                                
                                let bestIndex = 0;
                                let minDistance = Infinity;
                                for (let i = 0; i < elements.length; i++) {
                                    let rect = elements[i].getBoundingClientRect();
                                    let dist = Math.abs(rect.top - 100);
                                    if (dist < minDistance) {
                                        minDistance = dist;
                                        bestIndex = i;
                                    }
                                }
                                return JSON.stringify({
                                    paragraphs: paragraphs,
                                    startIndex: bestIndex
                                 });
                            }
                        }
                        
                        let paragraphs = [];
                        let elements = [];
                        
                        const containerSelector = "$containerSelectorStrEscaped";
                        const pSelector = "$pSelEscaped";
                        const excludeClass = "$excludeClassesStrEscaped";
                        const siteJunk = [$siteJunkJson];
                        const requiresBrPrep = $requiresBrPrepVal;
                        
                        function isJunk(text) {
                            let t = text.toLowerCase().trim();
                            if (t.length < 5) {
                                if (/[\u4e00-\u9fa5]{2,}/.test(text) && t.length >= 2) {
                                    // Keep short Chinese phrases
                                } else {
                                    return true;
                                }
                            }
                            if (t.includes("ad-blocker") || t.includes("adblocker") || t.includes("ad block") || t.includes("adblock") || t.includes("please disable") || t.includes("stop your ad blocker") || t.includes("ad blocker detected")) return true;
                        
                            if (t.includes(".com") || t.includes(".org") || t.includes(".net") || t.includes(".me") || t.includes(".xyz") || t.includes("http://") || t.includes("https://")) {
                                if (t.length < 100) return true;
                            }
                        
                            const promoKeywords = [
                                "join our discord", "join discord", "patreon", "support me", "support the author",
                                "rate this", "please review", "please rate", "author's note", "author note",
                                "editor's note", "editor note",
                                "find any errors", "broken links", "report us", "if you find any",
                                "next chapter", "previous chapter", "table of contents", "read online free", "read online for free",
                                "unlocked chapters", "bonus chapters", "sign up", "sign in", "subscribe to",
                                "follow my page", "download our app", "read this novel", "other novel", "like this book",
                                "stop your ad blocker", "ad blocker detected", "本章未完", "点击下一页", "继续阅读", "本章完", "（本章未完）", "(本章完)",
                                "最新网址", "手机用户请浏览", "更多精彩内容", "投推荐票", "上一章", "下一章", "目录", "书架", "加入书架", "返回封面"
                            ];
                        
                            if (t.length < 250) {
                                for (let keyword of promoKeywords) {
                                    if (t.includes(keyword)) return true;
                                }
                                for (let keyword of siteJunk) {
                                    if (t.includes(keyword.toLowerCase())) return true;
                                }
                            }
                            return false;
                        }
                        
                        function prepareBrParagraphs(contentEl) {
                            if (!contentEl) return;
                            if (contentEl.querySelector('.wtr-line-segment') || contentEl.querySelector('.wtr-focus-highlight')) return;
                            
                            const isTwkan = window.location.hostname.includes("twkan") || window.location.hostname.includes("ttkan") || window.location.href.includes("twkan") || window.location.href.includes("ttkan");
                            if (isTwkan) {
                                contentEl.querySelectorAll("div.txtad, div.txtcenter, div.ad, script, noscript, iframe, ins, .ad-placement, #ad-container").forEach(el => el.remove());
                                let paragraphs = [];
                                let currentPart = [];
                                
                                function flushPart() {
                                    if (currentPart.length > 0) {
                                        let joined = currentPart.join(" ").trim();
                                        joined = joined.replace(/^[\u2003\u3000\t ]+/g, "").trim();
                                        if (joined.length > 5) {
                                            paragraphs.push(joined);
                                        }
                                        currentPart = [];
                                    }
                                }
                                
                                let children = Array.from(contentEl.childNodes);
                                children.forEach(node => {
                                    if (node.nodeType === 3) {
                                        let txt = node.textContent.trim();
                                        if (txt) currentPart.push(txt);
                                    } else if (node.nodeType === 1) {
                                        let tagName = node.tagName.toLowerCase();
                                        if (tagName === 'br') {
                                            flushPart();
                                        } else if (tagName === 'font' || tagName === 'span' || tagName === 'b' || tagName === 'i' || tagName === 'strong' || tagName === 'em') {
                                            let txt = node.innerText || node.textContent;
                                            txt = txt.trim();
                                            if (txt) currentPart.push(txt);
                                        } else {
                                            flushPart();
                                            let txt = node.innerText || node.textContent;
                                            txt = txt.trim();
                                            if (txt.length > 5) {
                                                paragraphs.push(txt);
                                            }
                                        }
                                    }
                                });
                                flushPart();
                                
                                let newHtml = "";
                                paragraphs.forEach(pText => {
                                    newHtml += '<span class="wtr-line-segment">' + pText + '</span><br><br>';
                                });
                                contentEl.innerHTML = newHtml;
                                return;
                            }
                            
                            let pTags = contentEl.querySelectorAll('p');
                            if (pTags.length > 5) return; 
                            
                            let html = contentEl.innerHTML;
                            let parts = html.split(/<br\s*\/?>/i);
                            let newParts = parts.map(part => {
                                let trimmed = part.replace(/<[^>]+>/g, '').trim();
                                if (trimmed.length > 5) {
                                    if (!part.trim().startsWith('<span class="wtr-line-segment"')) {
                                        return '<span class="wtr-line-segment">' + part + '</span>';
                                    }
                                }
                                return part;
                            });
                            contentEl.innerHTML = newParts.join('<br>');
                        }

                        let containers = [];
                        if (containerSelector) {
                            let rawContainers = Array.from(document.querySelectorAll(containerSelector));
                            containers = rawContainers.filter(c => !rawContainers.some(other => other !== c && other.contains(c)));
                        }

                        if (containers.length > 0) {
                            let seenPTags = new Set();
                            containers.forEach(contentEl => {
                                if (requiresBrPrep) {
                                    prepareBrParagraphs(contentEl);
                                }
                                let rawPTags = Array.from(contentEl.querySelectorAll(pSelector));
                                let pTags = rawPTags.filter(p => !rawPTags.some(parent => parent !== p && parent.contains(p)));
                                
                                pTags.forEach(p => {
                                    if (!p.closest(excludeClass)) {
                                        if (!seenPTags.has(p)) {
                                            seenPTags.add(p);
                                            let text = p.innerText.trim();
                                            if (text.length > 5 && !isJunk(text)) {
                                                paragraphs.push(text);
                                                elements.push(p);
                                            }
                                        }
                                    }
                                });
                            });
                        }
                        
                        if (paragraphs.length === 0) {
                            let bestContainer = null;
                            let maxPLength = 0;
                            document.querySelectorAll('div, article, section').forEach(el => {
                                if (!el.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar')) {
                                    let pList = el.querySelectorAll('p');
                                    if (pList.length > maxPLength) {
                                        maxPLength = pList.length;
                                        bestContainer = el;
                                    }
                                }
                            });

                            if (bestContainer && maxPLength > 3) {
                                bestContainer.querySelectorAll('p').forEach(p => {
                                    let text = p.innerText.trim();
                                    if (text.length > 5 && !isJunk(text)) {
                                        paragraphs.push(text);
                                        elements.push(p);
                                    }
                                });
                            } else {
                                let pTags = document.querySelectorAll('p, li, h1, h2, h3, [class*="paragraph"], [id*="paragraph"]');
                                pTags.forEach(p => {
                                    let t = p.innerText.trim();
                                    let isChinese = /[\u4e00-\u9fa5]/.test(t);
                                    let isValidLength = isChinese ? t.length > 5 : t.length > 15;
                                    if (isValidLength && !p.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar, .menu, #menu')) {
                                        if (!isJunk(t)) {
                                            paragraphs.push(t);
                                            elements.push(p);
                                        }
                                    }
                                });
                            }
                        }

                        document.querySelectorAll('[data-wtr-index]').forEach(el => el.removeAttribute('data-wtr-index'));
                        elements.forEach((el, index) => {
                            el.setAttribute('data-wtr-index', index.toString());
                        });

                        let bestIndex = 0;
                        let minDistance = Infinity;
                        for (let i = 0; i < elements.length; i++) {
                            let rect = elements[i].getBoundingClientRect();
                            let dist = Math.abs(rect.top - 100);
                            if (dist < minDistance) {
                                minDistance = dist;
                                bestIndex = i;
                            }
                        }

                        return JSON.stringify({
                            paragraphs: paragraphs,
                            startIndex: bestIndex
                        });
                    } catch (e) {
                        return JSON.stringify({
                            error: e.toString()
                        });
                    }
                };
                return window.__wtrTextExtractor();
            })();
        """.trimIndent()
    }

    fun buildPreExtractJs(
        containerSelectorStrEscaped: String,
        pSelEscaped: String,
        excludeClassesStrEscaped: String,
        requiresBrPrepVal: String,
        siteJunkJson: String
    ): String {
        return """
                        (function() {
                            let paragraphs = [];
                            let host = window.location.hostname;
                            
                            const containerSelector = "$containerSelectorStrEscaped";
                            const pSelector = "$pSelEscaped";
                            const excludeClass = "$excludeClassesStrEscaped";
                            const siteJunk = [$siteJunkJson];
                            const requiresBrPrep = $requiresBrPrepVal;
                            
                            function isJunk(text) {
                                let t = text.toLowerCase().trim();
                                if (t.length < 5) {
                                    if (/[\u4e00-\u9fa5]{2,}/.test(text) && t.length >= 2) {
                                        // Keep short Chinese phrases
                                    } else {
                                        return true;
                                    }
                                }
                                if (t.includes("ad-blocker") || t.includes("adblocker") || t.includes("ad block") || t.includes("adblock") || t.includes("please disable") || t.includes("stop your ad blocker") || t.includes("ad blocker detected")) return true;
                                
                                if (t.includes(".com") || t.includes(".org") || t.includes(".net") || t.includes(".me") || t.includes(".xyz") || t.includes("http://") || t.includes("https://")) {
                                    if (t.length < 100) return true;
                                }
                                
                                const promoKeywords = [
                                    "join our discord", "join discord", "patreon", "support me", "support the author",
                                    "rate this", "please review", "please rate", "author's note", "author note",
                                    "editor's note", "editor note",
                                    "find any errors", "broken links", "report us", "if you find any",
                                    "next chapter", "previous chapter", "table of contents", "read online free", "read online for free",
                                    "unlocked chapters", "bonus chapters", "sign up", "sign in", "subscribe to",
                                    "follow my page", "download our app", "read this novel", "other novel", "like this book",
                                    "stop your ad blocker", "ad blocker detected", "本章未完", "点击下一页", "继续阅读", "本章完", "（本章未完）", "(本章完)",
                                    "最新网址", "手机用户请浏览", "更多精彩内容", "投推荐票", "上一章", "下一章", "目录", "书架", "加入书架", "返回封面"
                                ];
                                
                                if (t.length < 250) {
                                    for (let keyword of promoKeywords) {
                                        if (t.includes(keyword)) return true;
                                    }
                                    for (let keyword of siteJunk) {
                                        if (t.includes(keyword.toLowerCase())) return true;
                                    }
                                }
                                return false;
                            }
                            
                            function prepareBrParagraphs(contentEl) {
                                if (!contentEl) return;
                                if (contentEl.querySelector('.wtr-line-segment') || contentEl.querySelector('.wtr-focus-highlight')) return;
                                
                                const isTwkan = window.location.hostname.includes("twkan") || window.location.hostname.includes("ttkan") || window.location.href.includes("twkan") || window.location.href.includes("ttkan");
                                if (isTwkan) {
                                    contentEl.querySelectorAll("div.txtad, div.txtcenter, div.ad, script, noscript, iframe, ins, .ad-placement, #ad-container").forEach(el => el.remove());
                                    let paragraphs = [];
                                    let currentPart = [];
                                    
                                    function flushPart() {
                                        if (currentPart.length > 0) {
                                            let joined = currentPart.join(" ").trim();
                                            joined = joined.replace(/^[\u2003\u3000\t ]+/g, "").trim();
                                            if (joined.length > 5) {
                                                paragraphs.push(joined);
                                            }
                                            currentPart = [];
                                        }
                                    }
                                    
                                    let children = Array.from(contentEl.childNodes);
                                    children.forEach(node => {
                                        if (node.nodeType === 3) {
                                            let txt = node.textContent.trim();
                                            if (txt) currentPart.push(txt);
                                        } else if (node.nodeType === 1) {
                                            let tagName = node.tagName.toLowerCase();
                                            if (tagName === 'br') {
                                                flushPart();
                                            } else if (tagName === 'font' || tagName === 'span' || tagName === 'b' || tagName === 'i' || tagName === 'strong' || tagName === 'em') {
                                                let txt = node.innerText || node.textContent;
                                                txt = txt.trim();
                                                if (txt) currentPart.push(txt);
                                            } else {
                                                flushPart();
                                                let txt = node.innerText || node.textContent;
                                                txt = txt.trim();
                                                if (txt.length > 5) {
                                                    paragraphs.push(txt);
                                                }
                                            }
                                        }
                                    });
                                    flushPart();
                                    
                                    let newHtml = "";
                                    paragraphs.forEach(pText => {
                                        newHtml += '<span class="wtr-line-segment">' + pText + '</span><br><br>';
                                    });
                                    contentEl.innerHTML = newHtml;
                                    return;
                                }
                                
                                let pTags = contentEl.querySelectorAll('p');
                                if (pTags.length > 5) return; 
                                
                                let html = contentEl.innerHTML;
                                if (html) {
                                    let parts = html.split(/<br\s*\/?>/i);
                                    let newParts = parts.map(part => {
                                        let trimmed = part.replace(/<[^>]+>/g, '').trim();
                                        if (trimmed.length > 5) {
                                            if (!part.trim().startsWith('<span class="wtr-line-segment"')) {
                                                return '<span class="wtr-line-segment">' + part + '</span>';
                                            }
                                        }
                                        return part;
                                    });
                                    contentEl.innerHTML = newParts.join('<br>');
                                }
                            }
                            
                            let containers = [];
                            if (containerSelector) {
                                let rawContainers = Array.from(document.querySelectorAll(containerSelector));
                                containers = rawContainers.filter(c => !rawContainers.some(other => other !== c && other.contains(c)));
                            }
                            
                            if (containers.length > 0) {
                                let seenPTags = new Set();
                                containers.forEach(contentEl => {
                                    if (requiresBrPrep) {
                                        prepareBrParagraphs(contentEl);
                                    }
                                    let rawPTags = Array.from(contentEl.querySelectorAll(pSelector));
                                    let pTags = rawPTags.filter(p => !rawPTags.some(parent => parent !== p && parent.contains(p)));
                                    
                                    pTags.forEach(p => {
                                        if (!p.closest(excludeClass)) {
                                            if (!seenPTags.has(p)) {
                                                seenPTags.add(p);
                                                let text = p.innerText.trim();
                                                if (text.length > 5 && !isJunk(text)) {
                                                    paragraphs.push(text);
                                                }
                                            }
                                        }
                                    });
                                });
                            }
                            
                            if (paragraphs.length === 0) {
                                let bestContainer = null;
                                let maxPLength = 0;
                                document.querySelectorAll('div, article, section').forEach(el => {
                                    if (!el.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar')) {
                                        let pList = el.querySelectorAll('p');
                                        if (pList.length > maxPLength) {
                                            maxPLength = pList.length;
                                            bestContainer = el;
                                        }
                                    }
                                });
                                
                                if (bestContainer && maxPLength > 3) {
                                    bestContainer.querySelectorAll('p').forEach(p => {
                                        let text = p.innerText.trim();
                                        if (text.length > 5 && !isJunk(text)) paragraphs.push(text);
                                    });
                                } else {
                                    let pTags = document.querySelectorAll('p, li, h1, h2, h3, [class*="paragraph"], [id*="paragraph"], .wtr-line-segment');
                                    pTags.forEach(p => {
                                        let t = p.innerText.trim();
                                        let isChinese = /[\u4e00-\u9fa5]/.test(t);
                                        let isValidLength = isChinese ? t.length > 5 : t.length > 15;
                                        if (isValidLength && !p.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar, .menu, #menu')) {
                                            if (!isJunk(t)) paragraphs.push(t);
                                        }
                                    });
                                }
                            }
                            return JSON.stringify(paragraphs);
                        })();
                        """.trimIndent()
    }

    fun buildAutoFocusHighlightJs(
        targetIndex: Int,
        containerSelectorStrEscaped: String,
        pSelEscaped: String,
        excludeClassesStrEscaped: String,
        requiresBrPrepVal: String,
        siteJunkJson: String
    ): String {
        return """
                (function() {
                    const targetIndex = $targetIndex;
                    
                    document.querySelectorAll('.wtr-focus-highlight').forEach(el => {
                        el.classList.remove('wtr-focus-highlight');
                        el.style.backgroundColor = '';
                        el.style.borderRadius = '';
                        el.style.padding = '';
                        el.style.transition = '';
                    });
                    
                    let fastTarget = document.querySelector('[data-wtr-index="' + targetIndex + '"]');
                    if (fastTarget) {
                        fastTarget.classList.add('wtr-focus-highlight');
                        fastTarget.style.transition = 'background-color 0.4s ease-in-out';
                        fastTarget.style.backgroundColor = 'rgba(255, 235, 59, 0.25)';
                        fastTarget.style.borderRadius = '6px';
                        fastTarget.style.padding = '4px 8px';
                        fastTarget.scrollIntoView({
                            behavior: 'smooth',
                            block: 'center'
                        });
                        return;
                    }

                    const host = window.location.hostname;
                    
                    const containerSelector = "$containerSelectorStrEscaped";
                    const pSelector = "$pSelEscaped";
                    const excludeClass = "$excludeClassesStrEscaped";
                    const siteJunk = [$siteJunkJson];
                    const requiresBrPrep = $requiresBrPrepVal;
                    
                    function isJunk(text) {
                        let t = text.toLowerCase().trim();
                        if (t.length < 5) {
                            if (/[\u4e00-\u9fa5]{2,}/.test(text) && t.length >= 2) {
                                // Keep short Chinese phrases
                            } else {
                                return true;
                            }
                        }
                        if (t.includes("ad-blocker") || t.includes("adblocker") || t.includes("ad block") || t.includes("adblock") || t.includes("please disable") || t.includes("stop your ad blocker") || t.includes("ad blocker detected")) return true;
                        
                        if (t.includes(".com") || t.includes(".org") || t.includes(".net") || t.includes(".me") || t.includes(".xyz") || t.includes("http://") || t.includes("https://")) {
                            if (t.length < 100) return true;
                        }
                        
                        const promoKeywords = [
                            "join our discord", "join discord", "patreon", "support me", "support the author",
                            "rate this", "please review", "please rate", "author's note", "author note",
                            "editor's note", "editor note",
                            "find any errors", "broken links", "report us", "if you find any",
                            "next chapter", "previous chapter", "table of contents", "read online free", "read online for free",
                            "unlocked chapters", "bonus chapters", "sign up", "sign in", "subscribe to",
                            "follow my page", "download our app", "read this novel", "other novel", "like this book",
                            "stop your ad blocker", "ad blocker detected", "本章未完", "点击下一页", "继续阅读", "本章完", "（本章未完）", "(本章完)",
                            "最新网址", "手机用户请浏览", "更多精彩内容", "投推荐票", "上一章", "下一章", "目录", "书架", "加入书架", "返回封面"
                        ];
                        
                        if (t.length < 250) {
                            for (let keyword of promoKeywords) {
                                if (t.includes(keyword)) return true;
                            }
                            for (let keyword of siteJunk) {
                                if (t.includes(keyword.toLowerCase())) return true;
                            }
                        }
                        return false;
                    }

                    function prepareBrParagraphs(contentEl) {
                        if (!contentEl) return;
                        if (contentEl.querySelector('.wtr-line-segment') || contentEl.querySelector('.wtr-focus-highlight')) return;
                        
                        const isTwkan = window.location.hostname.includes("twkan") || window.location.hostname.includes("ttkan") || window.location.href.includes("twkan") || window.location.href.includes("ttkan");
                        if (isTwkan) {
                            contentEl.querySelectorAll("div.txtad, div.txtcenter, div.ad, script, noscript, iframe, ins, .ad-placement, #ad-container").forEach(el => el.remove());
                            let paragraphs = [];
                            let currentPart = [];
                            
                            function flushPart() {
                                if (currentPart.length > 0) {
                                    let joined = currentPart.join(" ").trim();
                                    joined = joined.replace(/^[\u2003\u3000\t ]+/g, "").trim();
                                    if (joined.length > 5) {
                                        paragraphs.push(joined);
                                    }
                                    currentPart = [];
                                }
                            }
                            
                            let children = Array.from(contentEl.childNodes);
                            children.forEach(node => {
                                if (node.nodeType === 3) {
                                    let txt = node.textContent.trim();
                                    if (txt) currentPart.push(txt);
                                } else if (node.nodeType === 1) {
                                    let tagName = node.tagName.toLowerCase();
                                    if (tagName === 'br') {
                                        flushPart();
                                    } else if (tagName === 'font' || tagName === 'span' || tagName === 'b' || tagName === 'i' || tagName === 'strong' || tagName === 'em') {
                                        let txt = node.innerText || node.textContent;
                                        txt = txt.trim();
                                        if (txt) currentPart.push(txt);
                                    } else {
                                        flushPart();
                                        let txt = node.innerText || node.textContent;
                                        txt = txt.trim();
                                        if (txt.length > 5) {
                                            paragraphs.push(txt);
                                        }
                                    }
                                }
                            });
                            flushPart();
                            
                            let newHtml = "";
                            paragraphs.forEach(pText => {
                                newHtml += '<span class="wtr-line-segment">' + pText + '</span><br><br>';
                            });
                            contentEl.innerHTML = newHtml;
                            return;
                        }
                        
                        let pTags = contentEl.querySelectorAll('p');
                        if (pTags.length > 5) return; 
                        
                        let html = contentEl.innerHTML;
                        if (html) {
                            let parts = html.split(/<br\s*\/?>/i);
                            let newParts = parts.map(part => {
                                let trimmed = part.replace(/<[^>]+>/g, '').trim();
                                if (trimmed.length > 5) {
                                    if (!part.trim().startsWith('<span class="wtr-line-segment"')) {
                                        return '<span class="wtr-line-segment">' + part + '</span>';
                                    }
                                }
                                return part;
                            });
                            contentEl.innerHTML = newParts.join('<br>');
                        }
                    }

                    let elements = [];
                    let containers = [];
                    if (containerSelector) {
                        let rawContainers = Array.from(document.querySelectorAll(containerSelector));
                        containers = rawContainers.filter(c => !rawContainers.some(other => other !== c && other.contains(c)));
                    }
                    
                    if (containers.length > 0) {
                        let seenPTags = new Set();
                        containers.forEach(contentEl => {
                            if (requiresBrPrep) {
                                prepareBrParagraphs(contentEl);
                            }
                            let rawPTags = Array.from(contentEl.querySelectorAll(pSelector));
                            let pTags = rawPTags.filter(p => !rawPTags.some(parent => parent !== p && parent.contains(p)));
                            
                            pTags.forEach(p => {
                                if (!p.closest(excludeClass)) {
                                    if (!seenPTags.has(p)) {
                                        seenPTags.add(p);
                                        let text = p.innerText.trim();
                                        if (text.length > 5 && !isJunk(text)) {
                                            elements.push(p);
                                        }
                                    }
                                }
                            });
                        });
                    }
                    
                    if (elements.length === 0) {
                        let bestContainer = null;
                        let maxPLength = 0;
                        document.querySelectorAll('div, article, section').forEach(el => {
                            if (!el.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar')) {
                                let pList = el.querySelectorAll('p');
                                if (pList.length > maxPLength) {
                                    maxPLength = pList.length;
                                    bestContainer = el;
                                }
                            }
                        });

                        if (bestContainer && maxPLength > 3) {
                            bestContainer.querySelectorAll('p').forEach(p => {
                                let text = p.innerText.trim();
                                if (text.length > 5 && !isJunk(text)) {
                                    elements.push(p);
                                }
                            });
                        } else {
                            let elems = document.querySelectorAll('p, li, h1, h2, h3, [class*="paragraph"], [id*="paragraph"], .wtr-line-segment');
                            elems.forEach(el => {
                                let t = el.innerText.trim();
                                let isChinese = /[\u4e00-\u9fa5]/.test(t);
                                let isValidLength = isChinese ? t.length > 5 : t.length > 15;
                                if (isValidLength && !el.closest('nav, footer, h1, fieldset, form, header, script, style, #comments, .comments, .nav, .footer, .sidebar, #sidebar, .menu, #menu')) {
                                    if (!isJunk(t)) {
                                        elements.push(el);
                                    }
                                }
                            });
                        }
                    }

                    document.querySelectorAll('.wtr-focus-highlight').forEach(el => {
                        el.classList.remove('wtr-focus-highlight');
                        el.style.backgroundColor = '';
                        el.style.borderRadius = '';
                        el.style.padding = '';
                        el.style.transition = '';
                    });

                    if (targetIndex >= 0 && targetIndex < elements.length) {
                        let targetEl = elements[targetIndex];
                        if (targetEl) {
                            targetEl.classList.add('wtr-focus-highlight');
                            targetEl.style.transition = 'background-color 0.4s ease-in-out';
                            targetEl.style.backgroundColor = 'rgba(255, 235, 59, 0.25)';
                            targetEl.style.borderRadius = '6px';
                            targetEl.style.padding = '4px 8px';
                            
                            targetEl.scrollIntoView({
                                behavior: 'smooth',
                                block: 'center'
                            });
                        }
                    }
                })();
            """.trimIndent()
    }

    fun buildClearHighlightJs(): String {
        return """
                (function() {
                    document.querySelectorAll('.wtr-focus-highlight').forEach(el => {
                        el.classList.remove('wtr-focus-highlight');
                        el.style.backgroundColor = '';
                        el.style.borderRadius = '';
                        el.style.padding = '';
                        el.style.transition = '';
                    });
                })();
            """.trimIndent()
    }

    fun buildNextChapterJs(): String {
        return """
                    (function() {
                        let host = window.location.hostname.toLowerCase();
                        
                        function isDangerousOrToggle(el) {
                            if (!el) return true;
                            let tag = el.tagName.toLowerCase();
                            if (tag === 'input' && (el.type === 'checkbox' || el.type === 'radio')) return true;
                            let id = (el.id || '').toLowerCase();
                            let cl = (el.className || '').toLowerCase();
                            let text = (el.innerText || el.textContent || '').toLowerCase();
                            
                            let badKeywords = ['auto-continue', 'autocontinue', 'toggle', 'switch', 'opt-in', 'checkbox', 'unlock', 'purchase', 'fastpass', 'coin', 'comment', 'review', 'opinion', 'share', 'like', 'vote'];
                            for (let kw of badKeywords) {
                                if (id.includes(kw) || cl.includes(kw) || text.includes(kw)) {
                                    return true;
                                }
                            }
                            return false;
                        }
                        
                        if (host.includes("webnovel.com")) {
                            let bookMatch = window.location.href.match(/\/book\/(\d+)\/(\d+)/);
                            if (bookMatch) {
                                let bookId = bookMatch[1];
                                let currentChapId = bookMatch[2];
                                let anchors = Array.from(document.querySelectorAll('a'));
                                
                                let candidateLinks = anchors.filter(a => {
                                    let href = a.getAttribute('href') || '';
                                    return href.includes('/book/' + bookId + '/') && 
                                           !href.includes(currentChapId) && 
                                           !isDangerousOrToggle(a);
                                });
                                
                                let nextLink = candidateLinks.find(a => {
                                    let t = (a.innerText || '').toLowerCase();
                                    let cl = (a.className || '').toLowerCase();
                                    return t.includes('next') || cl.includes('next') || cl.includes('chap');
                                });
                                
                                if (nextLink) {
                                    nextLink.click();
                                    return true;
                                }
                            }
                            
                            // Fallback for Webnovel: try clicking standard bottom elements but excluding toggles
                            let nextElements = Array.from(document.querySelectorAll('.btn-next, .next, .next-chapter, .next_chap, a[class*="next"], button[class*="next"]'));
                            let safeNext = nextElements.find(el => !isDangerousOrToggle(el));
                            if (safeNext) {
                                safeNext.click();
                                return true;
                            }
                            
                            // Scroll down as dynamic backup trigger
                            window.scrollTo(0, document.body.scrollHeight);
                            return true;
                        }
                        
                        if (host.includes("timotxt") || host.includes("novel543") || host.includes("twkan") || host.includes("ttkan")) {
                            let nextElements = Array.from(document.querySelectorAll('a, button'));
                            
                            function getValidTarget(keywords) {
                                return nextElements.find(el => {
                                    let t = (el.innerText || el.textContent || '').trim();
                                    return keywords.some(k => t === k || t.includes(k)) && !isDangerousOrToggle(el);
                                });
                            }
                            
                            let target = getValidTarget(['下一章', 'Next Chapter', '下一頁', '下一页', 'Next Page']);
                            
                            if (target) {
                                target.click();
                                return true;
                            }
                        }
                        
                        // General case
                        let nextElements = Array.from(document.querySelectorAll('.btn-next, .next, .next-chapter, .next_chap, .next-page, a[class*="next"], button[class*="next"], a[id*="next"], button[id*="next"]'));
                        let safeNext = nextElements.find(el => !isDangerousOrToggle(el));
                        if (safeNext) {
                            safeNext.click();
                            return true;
                        } else {
                            let linksAndButtons = Array.from(document.querySelectorAll('a, button font, a font'));
                            let target = linksAndButtons.find(l => {
                                let txt = (l.innerText || l.textContent || '').toLowerCase();
                                return (txt.includes('next') || txt.includes('next chapter') || txt.includes('下一章') || txt.includes('下一页')) && !isDangerousOrToggle(l);
                            });
                            if (target) {
                                let actualEl = target.tagName.toLowerCase() === 'font' ? target.parentElement : target;
                                actualEl.click();
                                return true;
                            } else {
                                let currentUrl = window.location.href;
                                let match = currentUrl.match(/chapter-(\d+)/);
                                if (match) {
                                    let nextNum = parseInt(match[1]) + 1;
                                    window.location.href = currentUrl.replace(/chapter-\d+/, 'chapter-' + nextNum);
                                    return true;
                                }
                            }
                        }
                        return false;
                    })();
                    """.trimIndent()
    }

    fun buildPlayJs(): String {
        return """
                        (function() {
                            if (window.speechSynthesis && window.speechSynthesis.paused) {
                                window.speechSynthesis.resume();
                            }
                            let playBtn = document.querySelector('button[aria-label*="Play"], button[title*="Play"], button[class*="play"], .play-btn, .btn-play, .play-pause-btn, .audio-player-button, .audio-play, #play-button, .play-icon');
                            if (playBtn) {
                                playBtn.click();
                            } else {
                                let buttons = Array.from(document.querySelectorAll('button, a, span, div.play'));
                                let target = buttons.find(b => {
                                    let t = (b.innerText || b.textContent || '').toLowerCase();
                                    return t.includes('play') || t.includes('listen') || t.includes('tts') || t.includes('开始朗读') || t.includes('播放');
                                });
                                if (target) target.click();
                            }
                        })();
                    """.trimIndent()
    }

    fun buildPauseJs(): String {
        return """
                        (function() {
                            if (window.speechSynthesis && window.speechSynthesis.speaking) {
                                window.speechSynthesis.pause();
                            }
                            let pauseBtn = document.querySelector('button[aria-label*="Pause"], button[title*="Pause"], button[class*="pause"], .pause-btn, .btn-pause, .play-pause-btn, .audio-player-button');
                            if (pauseBtn) {
                                pauseBtn.click();
                            } else {
                                let buttons = Array.from(document.querySelectorAll('button, a, span'));
                                let target = buttons.find(b => b.innerText && b.innerText.toLowerCase().includes('pause'));
                                if (target) target.click();
                            }
                        })();
                    """.trimIndent()
    }

    fun buildNextJs(): String {
        return """
                        (function() {
                            let nextBtn = document.querySelector('.btn-next, .next, .next-chapter, a[class*="next"], button[class*="next"]');
                            if (nextBtn) {
                                nextBtn.click();
                            } else {
                                let links = Array.from(document.querySelectorAll('a, button'));
                                let target = links.find(l => l.innerText && (l.innerText.toLowerCase().includes('next') || l.innerText.toLowerCase().includes('next chapter')));
                                if (target) {
                                    target.click();
                                } else {
                                    let currentUrl = window.location.href;
                                    let match = currentUrl.match(/chapter-(\d+)/);
                                    if (match) {
                                        let nextNum = parseInt(match[1]) + 1;
                                        window.location.href = currentUrl.replace(/chapter-\d+/, 'chapter-' + nextNum);
                                    }
                                }
                            }
                        })();
                    """.trimIndent()
    }

    fun buildPrevJs(): String {
        return """
                        (function() {
                            function isDangerousOrToggle(el) {
                                if (!el) return true;
                                let tag = el.tagName.toLowerCase();
                                if (tag === 'input' && (el.type === 'checkbox' || el.type === 'radio')) return true;
                                return false;
                            }

                            let prevBtn = document.querySelector('.btn-prev, .prev, .prev-chapter, .prev_chap, .prev-page, a[class*="prev"], button[class*="prev"], a[id*="prev"], button[id*="prev"]');
                            if (prevBtn) {
                                prevBtn.click();
                                if (prevBtn.tagName.toLowerCase() === 'a') {
                                    let href = prevBtn.getAttribute('href');
                                    if (href && href !== '#' && !href.startsWith('javascript:')) {
                                        if (href.startsWith('/')) href = window.location.origin + href;
                                        window.location.href = href;
                                    }
                                }
                            } else {
                                let links = Array.from(document.querySelectorAll('a, button font, a font'));
                                let target = links.find(l => {
                                    let txt = (l.innerText || l.textContent || '').toLowerCase();
                                    return (txt.includes('prev') || txt.includes('previous') || txt.includes('上一章') || txt.includes('上一页')) && !isDangerousOrToggle(l);
                                });
                                if (target) {
                                    let actualEl = target.tagName.toLowerCase() === 'font' ? target.parentElement : target;
                                    actualEl.click();
                                    if (actualEl.tagName.toLowerCase() === 'a') {
                                        let href = actualEl.getAttribute('href');
                                        if (href && href !== '#' && !href.startsWith('javascript:')) {
                                            if (href.startsWith('/')) href = window.location.origin + href;
                                            window.location.href = href;
                                        }
                                    }
                                } else {
                                    let currentUrl = window.location.href;
                                    let match = currentUrl.match(/chapter-(\d+)/);
                                    if (match) {
                                        let prevNum = parseInt(match[1]) - 1;
                                        if (prevNum > 0) {
                                            window.location.href = currentUrl.replace(/chapter-\d+/, 'chapter-' + prevNum);
                                        }
                                    }
                                }
                            }
                        })();
                    """.trimIndent()
    }

    fun getSiteSupportParams(url: String): SiteSupportParams {
        val support = WebsiteSupportRegistry.findSupport(url)
        val containerSelectorStr = support?.containerSelectors?.joinToString(", ") ?: ""
        val pSel = support?.paragraphSelector ?: "p, .wtr-line-segment"
        val excludeClasses = (support?.excludeSelectors ?: emptyList()).ifEmpty {
            CommonSelectors.COMMON_EXCLUDE
        }
        val excludeClassesStr = excludeClasses.joinToString(", ")
        val requiresBrPrepVal = if (support?.requiresBrPreparation == true) "true" else "false"
        val siteJunkList = support?.siteSpecificJunkKeywords ?: emptyList()
        val siteJunkJson = siteJunkList.joinToString(separator = ", ") { "\"${it.replace("\"", "\\\"")}\"" }

        val containerSelectorStrEscaped = containerSelectorStr.replace("\"", "\\\"")
        val pSelEscaped = pSel.replace("\"", "\\\"")
        val excludeClassesStrEscaped = excludeClassesStr.replace("\"", "\\\"")

        return SiteSupportParams(
            containerSelectorStr = containerSelectorStr,
            pSel = pSel,
            excludeClassesStr = excludeClassesStr,
            requiresBrPrepVal = requiresBrPrepVal,
            siteJunkJson = siteJunkJson,
            containerSelectorStrEscaped = containerSelectorStrEscaped,
            pSelEscaped = pSelEscaped,
            excludeClassesStrEscaped = excludeClassesStrEscaped
        )
    }

    data class SiteSupportParams(
        val containerSelectorStr: String,
        val pSel: String,
        val excludeClassesStr: String,
        val requiresBrPrepVal: String,
        val siteJunkJson: String,
        val containerSelectorStrEscaped: String,
        val pSelEscaped: String,
        val excludeClassesStrEscaped: String
    )

    suspend fun performGeminiTranslation(
        context: Context,
        webView: WebView,
        urlVal: String,
        geminiApiKey: String
    ) {
        val params = getSiteSupportParams(urlVal)

        val extractionJs = buildGeminiExtractionJs(
            containerSelectorStr = params.containerSelectorStr,
            pSel = params.pSel,
            excludeClassesStr = params.excludeClassesStr,
            requiresBrPrepVal = params.requiresBrPrepVal
        )
        val paragraphsJson = suspendCancellableCoroutine<String> { continuation ->
            webView.evaluateJavascript(extractionJs) { result ->
                if (continuation.isActive) continuation.resume(result ?: "[]")
            }
        }
        val cleanJson = if (paragraphsJson.startsWith("\"") && paragraphsJson.endsWith("\"")) {
            try { org.json.JSONTokener(paragraphsJson).nextValue() as String } catch(e: Exception) { paragraphsJson }
        } else paragraphsJson
        val paragraphsList = mutableListOf<String>()
        try {
            val jsonArray = org.json.JSONArray(cleanJson)
            for (i in 0 until jsonArray.length()) paragraphsList.add(jsonArray.getString(i))
        } catch (e: Exception) {}
        if (paragraphsList.isNotEmpty()) {
            // --- Smart checks: Chinese content detection + minimum paragraph count ---
            val allExtractedText = paragraphsList.joinToString(" ")
            val isChinese = com.paras.novelreaderkt.NovelContextManager.isChineseContent(allExtractedText)
            if (!isChinese) {
                WtrLogManager.log(context, "Gemini: skipping non-Chinese content on $urlVal")
            } else if (paragraphsList.size < 3) {
                WtrLogManager.log(context, "Gemini: skipping page with only ${paragraphsList.size} paragraphs (likely info/nav page)")
            } else {
                // --- Load novel context (glossary) if novel is bookmarked ---
                val parsedTitle = WebsiteSupportRegistry.extractNovelAndChapter(webView.title ?: "", urlVal)
                val novelTitle = parsedTitle.first
                val novelKey = com.paras.novelreaderkt.NovelContextManager.buildNovelKey(urlVal, novelTitle)
                val hasBookmark = com.paras.novelreaderkt.NovelContextManager.hasBookmarkedNovel(context, urlVal, novelTitle)
                val novelContext = if (hasBookmark) {
                    com.paras.novelreaderkt.NovelContextManager.buildContextString(context, novelKey)
                } else null
                if (novelContext != null) {
                    WtrLogManager.log(context, "Gemini: loaded glossary context for $novelTitle (${novelContext.length} chars)")
                }

                val injectionJs = withContext(Dispatchers.IO) {
                    val translatedList = com.paras.novelreaderkt.GeminiTranslator.translateParagraphs(paragraphsList, geminiApiKey, novelContext)
                    val translationMapJson = org.json.JSONArray()
                    translatedList.forEachIndexed { index, text ->
                        val obj = org.json.JSONObject()
                        obj.put("id", index)
                        obj.put("text", text)
                        translationMapJson.put(obj)
                    }
                    // Auto-detect terms from this translation (always, not just when bookmarked)
                    // This builds the glossary progressively as the user reads
                    try {
                        com.paras.novelreaderkt.NovelContextManager.autoDetectTermsFromTranslation(context, novelKey, paragraphsList, translatedList)
                        // Store novel info for context file UI
                        com.paras.novelreaderkt.NovelContextManager.storeOrUpdateNovelReadingInfo(context, novelKey, novelTitle, urlVal, hasBookmark)
                    } catch (e: Exception) { e.printStackTrace() }
                    val escapedJsonString = org.json.JSONObject.quote(translationMapJson.toString())
                    """
                        (function() {
                            try {
                                const translations = JSON.parse(${escapedJsonString});
                                translations.forEach(item => {
                                    const el = document.querySelector('[wtr-translation-id="' + item.id + '"]');
                                    if (el) el.innerHTML = item.text;
                                });
                                return "success";
                            } catch(e) { return "error: " + e.toString(); }
                        })();
                    """.trimIndent()
                }
                suspendCancellableCoroutine<String> { continuation ->
                    webView.evaluateJavascript(injectionJs) { result ->
                        if (continuation.isActive) continuation.resume(result ?: "")
                    }
                }
                // Inject name highlighting CSS and convert <wtr-name> tags to styled spans
                injectNameHighlightCss(webView)
                convertNameTagsToSpans(webView)
            }
        }
    }
}

private fun injectNameHighlightCss(webView: WebView) {
    val js = """
        (function() {
            if (document.getElementById('wtr-name-highlight-style')) return;
            var style = document.createElement('style');
            style.id = 'wtr-name-highlight-style';
            style.type = 'text/css';
            style.innerHTML = `
                wtr-name {
                    color: #64b5f6 !important;
                    font-weight: bold !important;
                    text-decoration: underline;
                    text-decoration-color: rgba(100, 181, 246, 0.4);
                    text-underline-offset: 3px;
                }
            `;
            document.head.appendChild(style);
        })();
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}

private fun convertNameTagsToSpans(webView: WebView) {
    val js = """
        (function() {
            document.querySelectorAll('wtr-name').forEach(tag => {
                var span = document.createElement('span');
                span.style.color = '#64b5f6';
                span.style.fontWeight = 'bold';
                span.style.textDecoration = 'underline';
                span.style.textDecorationColor = 'rgba(100, 181, 246, 0.4)';
                span.style.textUnderlineOffset = '3px';
                span.textContent = tag.textContent;
                tag.parentNode.replaceChild(span, tag);
            });
        })();
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}