(function () {
    var SUPPORT = {
        btc: { label: "BTC Network (Native SegWit)", address: "bc1q7r5hnwsxkz9krrekkwvs0xalapumsjca27su4j" },
        bnb: { label: "BNB Smart Chain (BEP20)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
        polygon: { label: "Polygon Network (POL / MATIC)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
        ethereum: { label: "Ethereum Network (ERC20)", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
        usdc: { label: "USDC · Ethereum / Polygon / BNB", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" },
        usdt: { label: "USDT · Ethereum / Polygon / BNB", address: "0x5a696aa4e9d9a83b25198151cf37a5c8c4621f34" }
    };

    var DEFAULT_THEME = "#7B8CFF";
    var snapshot = { hasRead: false, hasWrite: false, total: 0, starred: 0, withPhone: 0, withEmail: 0, contacts: [] };
    var activeFilter = "all";
    var searchQuery = "";
    var editingContactId = -1;
    var activeDetailContact = null;
    var pendingDeleteId = -1;
    var toastTimer = 0;

    function $(id) {
        return document.getElementById(id);
    }

    function showToast(msg) {
        var toast = $("toast");
        toast.textContent = msg;
        toast.className = "toast show";
        window.clearTimeout(toastTimer);
        toastTimer = window.setTimeout(function () {
            toast.className = "toast";
        }, 2300);
    }

    function validHex(value) {
        var hex = (value || "").replace(/\s/g, "");
        if (hex && hex.charAt(0) !== "#") hex = "#" + hex;
        return /^#[0-9a-fA-F]{6}$/.test(hex) ? hex.toUpperCase() : null;
    }

    function applyTheme(value, save) {
        var hex = validHex(value);
        if (!hex) return false;
        var r = parseInt(hex.substr(1, 2), 16);
        var g = parseInt(hex.substr(3, 2), 16);
        var b = parseInt(hex.substr(5, 2), 16);
        var lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
        var onAccent = lum > 0.56 ? "#0b0e17" : "#ffffff";

        var root = document.documentElement;
        root.style.setProperty("--accent", hex);
        root.style.setProperty("--accent-rgb", r + "," + g + "," + b);
        root.style.setProperty("--accent-dim", "rgba(" + r + "," + g + "," + b + ",0.16)");
        root.style.setProperty("--on-accent", onAccent);

        $("themePreview").style.backgroundColor = hex;
        $("themeHex").value = hex;
        if (save) {
            try { localStorage.setItem("uniqueSelectContacts.theme", hex); } catch (ignored) {}
            if (window.AndroidContacts) AndroidContacts.saveThemeColor(hex);
        }
        return true;
    }

    function switchTab(tabId) {
        var btns = document.querySelectorAll(".tab-btn");
        for (var i = 0; i < btns.length; i++) {
            var isTarget = btns[i].getAttribute("data-tab") === tabId;
            btns[i].className = "tab-btn" + (isTarget ? " active" : "");
        }
        var panels = document.querySelectorAll(".tab-panel");
        for (var j = 0; j < panels.length; j++) {
            var show = panels[j].id === tabId;
            panels[j].className = "tab-panel" + (show ? " active" : "");
        }
    }

    function openModal(id) {
        $(id).style.display = "flex";
    }

    function closeModal(id) {
        $(id).style.display = "none";
    }

    function closeAllModals() {
        var overlays = document.querySelectorAll(".modal-overlay");
        for (var i = 0; i < overlays.length; i++) overlays[i].style.display = "none";
    }

    function getFilteredContacts() {
        var list = snapshot.contacts || [];
        var q = searchQuery.toLowerCase().trim();
        var out = [];
        for (var i = 0; i < list.length; i++) {
            var c = list[i];
            if (activeFilter === "starred" && !c.starred) continue;
            if (activeFilter === "phone" && !c.primaryPhone) continue;
            if (activeFilter === "email" && !c.primaryEmail) continue;
            if (q) {
                var hay = (c.displayName + " " + c.primaryPhone + " " + c.primaryEmail + " " + c.company + " " + c.note).toLowerCase();
                if (hay.indexOf(q) === -1) continue;
            }
            out.push(c);
        }
        return out;
    }

    function renderContactsList() {
        var box = $("contactsList");
        while (box.firstChild) box.removeChild(box.firstChild);

        if (!snapshot.hasRead) {
            var emptyPerm = document.createElement("div");
            emptyPerm.className = "empty-state-box";
            emptyPerm.innerHTML = '<div class="empty-glyph">⚑</div><div class="empty-title">Allow Contacts permission to view your address book.</div>';
            var grantBtn = document.createElement("button");
            grantBtn.type = "button";
            grantBtn.className = "btn-grant-mini";
            grantBtn.textContent = "Allow Access";
            grantBtn.addEventListener("click", function () {
                if (window.AndroidContacts) AndroidContacts.requestPermissions();
            });
            emptyPerm.appendChild(grantBtn);
            box.appendChild(emptyPerm);
            $("filterShowing").textContent = "Locked";
            return;
        }

        var filtered = getFilteredContacts();
        $("filterShowing").textContent = filtered.length + " shown";

        if (filtered.length === 0) {
            var empty = document.createElement("div");
            empty.className = "empty-state-box";
            empty.innerHTML = '<div class="empty-glyph">◌</div><div class="empty-title">' +
                (searchQuery || activeFilter !== "all" ? "No matching contacts." : "No contacts yet. Tap + New below to add one.") +
                "</div>";
            box.appendChild(empty);
            return;
        }

        for (var i = 0; i < filtered.length; i++) {
            (function (c) {
                var row = document.createElement("div");
                row.className = "contact-row";

                var avatar = document.createElement("div");
                avatar.className = "contact-avatar" + (c.starred ? " starred" : "");
                avatar.textContent = (c.displayName || "?").charAt(0).toUpperCase();

                var meta = document.createElement("div");
                meta.className = "contact-meta";
                var name = document.createElement("div");
                name.className = "contact-name";
                name.textContent = c.displayName || "Unnamed";
                var sub = document.createElement("div");
                sub.className = "contact-sub";
                sub.textContent = c.primaryPhone || c.primaryEmail || c.company || "No phone or email";
                meta.appendChild(name);
                meta.appendChild(sub);

                var acts = document.createElement("div");
                acts.className = "contact-row-actions";

                var starBtn = document.createElement("button");
                starBtn.type = "button";
                starBtn.className = "mini-action-btn" + (c.starred ? " star-on" : "");
                starBtn.textContent = c.starred ? "★" : "☆";
                starBtn.title = "Favorite";
                starBtn.addEventListener("click", function (ev) {
                    ev.stopPropagation();
                    toggleStar(c.id, !c.starred);
                });
                acts.appendChild(starBtn);

                if (c.primaryPhone) {
                    var dialBtn = document.createElement("button");
                    dialBtn.type = "button";
                    dialBtn.className = "mini-action-btn dial-btn";
                    dialBtn.textContent = "☎";
                    dialBtn.title = "Call " + c.primaryPhone;
                    dialBtn.addEventListener("click", function (ev) {
                        ev.stopPropagation();
                        if (window.AndroidContacts) AndroidContacts.dialNumber(c.primaryPhone);
                    });
                    acts.appendChild(dialBtn);
                }

                row.appendChild(avatar);
                row.appendChild(meta);
                row.appendChild(acts);
                row.addEventListener("click", function () {
                    openDetailModal(c);
                });
                box.appendChild(row);
            })(filtered[i]);
        }
    }

    function renderSnapshot(data) {
        snapshot = data || { hasRead: false, hasWrite: false, total: 0, starred: 0, withPhone: 0, withEmail: 0, contacts: [] };
        var total = Number(snapshot.total || 0);
        var starred = Number(snapshot.starred || 0);
        var withPhone = Number(snapshot.withPhone || 0);
        var withEmail = Number(snapshot.withEmail || 0);

        $("displayTotal").textContent = total + (total === 1 ? " Contact" : " Contacts");
        $("tabContactCount").textContent = String(total);
        $("chipStarred").textContent = "★ " + starred + " Favorites";
        $("chipNumbers").textContent = withPhone + " With Phone";
        $("metaTotalContacts").textContent = String(total);
        $("metaWithPhone").textContent = String(withPhone);
        $("metaWithEmail").textContent = String(withEmail);

        if (!snapshot.hasRead) {
            $("stateIndicator").textContent = "ACCESS";
            $("stateIndicator").className = "state-pill state-warn";
            $("btnGrantPerm").style.display = "inline-block";
            $("favSwitchBox").style.display = "none";
        } else {
            $("stateIndicator").textContent = "READY";
            $("stateIndicator").className = "state-pill state-on";
            $("btnGrantPerm").style.display = "none";
            $("favSwitchBox").style.display = "flex";
        }

        renderContactsList();
    }

    function refreshContacts() {
        if (!window.AndroidContacts) return;
        try {
            renderSnapshot(JSON.parse(AndroidContacts.getSnapshot()));
        } catch (ignored) {}
    }

    function toggleStar(contactId, nextState) {
        if (!window.AndroidContacts) return;
        if (AndroidContacts.setStarred(contactId, nextState)) {
            refreshContacts();
            if (activeDetailContact && activeDetailContact.id === contactId) {
                activeDetailContact.starred = nextState;
                $("btnDetailStar").textContent = nextState ? "★" : "☆";
            }
            showToast(nextState ? "Added to favorites." : "Removed from favorites.");
        }
    }

    function openDetailModal(c) {
        activeDetailContact = c;
        $("detailAvatar").textContent = (c.displayName || "?").charAt(0).toUpperCase();
        $("detailName").textContent = c.displayName || "Unnamed";
        $("detailCompany").textContent = c.company || (c.starred ? "★ Favorite Contact" : "Saved on phone");
        $("btnDetailStar").textContent = c.starred ? "★" : "☆";

        var body = $("detailBody");
        while (body.firstChild) body.removeChild(body.firstChild);

        var phones = c.phones || [];
        for (var i = 0; i < phones.length; i++) {
            (function (p) {
                var item = document.createElement("div");
                item.className = "detail-item";
                var info = document.createElement("div");
                info.className = "detail-item-info";
                info.innerHTML = '<div class="detail-item-lbl">' + escapeHtml(p.label || "Phone") + '</div>' +
                    '<div class="detail-item-val">' + escapeHtml(p.number) + "</div>";
                var acts = document.createElement("div");
                acts.className = "detail-item-acts";

                var bDial = document.createElement("button");
                bDial.type = "button"; bDial.className = "detail-act-btn"; bDial.textContent = "Call";
                bDial.addEventListener("click", function () { AndroidContacts.dialNumber(p.number); });

                var bSms = document.createElement("button");
                bSms.type = "button"; bSms.className = "detail-act-btn"; bSms.textContent = "Message";
                bSms.addEventListener("click", function () { AndroidContacts.sendSms(p.number); });

                var bCopy = document.createElement("button");
                bCopy.type = "button"; bCopy.className = "detail-act-btn"; bCopy.textContent = "Copy";
                bCopy.addEventListener("click", function () {
                    AndroidContacts.copyText(p.number);
                    showToast("Phone copied.");
                });

                acts.appendChild(bDial);
                acts.appendChild(bSms);
                acts.appendChild(bCopy);
                item.appendChild(info);
                item.appendChild(acts);
                body.appendChild(item);
            })(phones[i]);
        }

        var emails = c.emails || [];
        for (var j = 0; j < emails.length; j++) {
            (function (em) {
                var item = document.createElement("div");
                item.className = "detail-item";
                var info = document.createElement("div");
                info.className = "detail-item-info";
                info.innerHTML = '<div class="detail-item-lbl">' + escapeHtml(em.label || "Email") + '</div>' +
                    '<div class="detail-item-val">' + escapeHtml(em.address) + "</div>";
                var acts = document.createElement("div");
                acts.className = "detail-item-acts";

                var bMail = document.createElement("button");
                bMail.type = "button"; bMail.className = "detail-act-btn"; bMail.textContent = "Email";
                bMail.addEventListener("click", function () { AndroidContacts.sendEmail(em.address); });

                var bCopy = document.createElement("button");
                bCopy.type = "button"; bCopy.className = "detail-act-btn"; bCopy.textContent = "Copy";
                bCopy.addEventListener("click", function () {
                    AndroidContacts.copyText(em.address);
                    showToast("Email copied.");
                });

                acts.appendChild(bMail);
                acts.appendChild(bCopy);
                item.appendChild(info);
                item.appendChild(acts);
                body.appendChild(item);
            })(emails[j]);
        }

        if (c.note) {
            var noteItem = document.createElement("div");
            noteItem.className = "detail-item";
            noteItem.innerHTML = '<div class="detail-item-info"><div class="detail-item-lbl">Notes</div><div class="detail-item-val">' + escapeHtml(c.note) + "</div></div>";
            body.appendChild(noteItem);
        }

        if (phones.length === 0 && emails.length === 0 && !c.note) {
            var blank = document.createElement("div");
            blank.className = "modal-desc";
            blank.textContent = "No phone numbers, emails, or notes saved yet.";
            body.appendChild(blank);
        }

        openModal("detailModal");
    }

    function startEditContact(c) {
        editingContactId = c.id;
        $("inputFirstName").value = c.firstName || c.displayName || "";
        $("inputLastName").value = c.lastName || "";
        $("inputPhone").value = c.primaryPhone || "";
        $("selectPhoneType").value = String(c.primaryPhoneType || 2);
        $("inputEmail").value = c.primaryEmail || "";
        $("inputCompany").value = c.company || "";
        $("inputNote").value = c.note || "";
        $("toggleStarred").checked = !!c.starred;
        $("tabAddLabel").textContent = "Edit";
        $("btnSaveLabel").textContent = "Update Contact";
        $("btnCancelEdit").style.display = "inline-block";
        closeModal("detailModal");
        switchTab("tab-add");
    }

    function resetContactForm() {
        editingContactId = -1;
        $("contactForm").reset();
        $("selectPhoneType").value = "2";
        $("toggleStarred").checked = false;
        $("tabAddLabel").textContent = "Add";
        $("btnSaveLabel").textContent = "Save Contact";
        $("btnCancelEdit").style.display = "none";
    }

    function submitContactForm() {
        if (!window.AndroidContacts) return;
        var first = $("inputFirstName").value.trim();
        var last = $("inputLastName").value.trim();
        var phone = $("inputPhone").value.trim();
        var phoneType = Number($("selectPhoneType").value || 2);
        var email = $("inputEmail").value.trim();
        var company = $("inputCompany").value.trim();
        var note = $("inputNote").value.trim();
        var starred = $("toggleStarred").checked;

        var resRaw = AndroidContacts.saveContact(editingContactId, first, last, phone, phoneType, email, company, note, starred);
        var res = {};
        try { res = JSON.parse(resRaw); } catch (ignored) {}
        if (!res.ok) {
            showToast(res.error || "Could not save contact.");
            return;
        }
        var wasEdit = editingContactId > 0;
        resetContactForm();
        refreshContacts();
        switchTab("tab-contacts");
        showToast(wasEdit ? "Contact updated." : "Contact saved.");
    }

    function scanDuplicates() {
        if (!window.AndroidContacts) return;
        var data = {};
        try { data = JSON.parse(AndroidContacts.scanDuplicates()); } catch (ignored) {}
        var groups = data.groups || [];
        var box = $("duplicatesList");
        while (box.firstChild) box.removeChild(box.firstChild);

        if (groups.length === 0) {
            var ok = document.createElement("div");
            ok.className = "modal-desc";
            ok.textContent = "No duplicate phone numbers or names found.";
            box.appendChild(ok);
        } else {
            for (var i = 0; i < groups.length; i++) {
                var g = groups[i];
                var grp = document.createElement("div");
                grp.className = "dup-group";
                var r = document.createElement("div");
                r.className = "dup-reason";
                r.textContent = g.reason;
                grp.appendChild(r);

                var items = g.items || [];
                for (var j = 0; j < items.length; j++) {
                    (function (item) {
                        var row = document.createElement("div");
                        row.className = "dup-item";
                        var lbl = document.createElement("span");
                        lbl.textContent = item.displayName + (item.primaryPhone ? " · " + item.primaryPhone : "");
                        var del = document.createElement("button");
                        del.type = "button";
                        del.className = "btn-danger-mini";
                        del.style.padding = "4px 8px";
                        del.textContent = "Remove";
                        del.addEventListener("click", function () {
                            if (AndroidContacts.deleteContact(item.id)) {
                                refreshContacts();
                                scanDuplicates();
                                showToast("Duplicate removed.");
                            }
                        });
                        row.appendChild(lbl);
                        row.appendChild(del);
                        grp.appendChild(row);
                    })(items[j]);
                }
                box.appendChild(grp);
            }
        }
        openModal("duplicatesModal");
    }

    function updateCryptoDisplay() {
        var key = $("selectCryptoCoin").value;
        var info = SUPPORT[key] || SUPPORT.btc;
        $("cryptoBadge").textContent = info.label;
        $("cryptoAddressDisplay").textContent = info.address;
    }

    function escapeHtml(str) {
        return String(str || "")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function setFilter(nextFilter) {
        activeFilter = nextFilter;
        $("favOnlyToggle").checked = (nextFilter === "starred");
        $("favToggleLabel").textContent = nextFilter === "starred" ? "FAV" : "ALL";
        var chips = document.querySelectorAll(".filter-chip");
        for (var i = 0; i < chips.length; i++) {
            var f = chips[i].getAttribute("data-filter");
            chips[i].className = "filter-chip" + (f === nextFilter ? " active" : "");
        }
        renderContactsList();
    }

    function bindEvents() {
        var tabBtns = document.querySelectorAll(".tab-btn");
        for (var i = 0; i < tabBtns.length; i++) {
            tabBtns[i].addEventListener("click", function () {
                switchTab(this.getAttribute("data-tab"));
            });
        }

        $("btnTheme").addEventListener("click", function () { openModal("themeModal"); });
        $("btnAbout").addEventListener("click", function () {
            updateCryptoDisplay();
            openModal("aboutModal");
        });
        $("btnRefresh").addEventListener("click", function () {
            var btn = $("btnRefresh");
            btn.className = "bottom-opt-btn syncing";
            refreshContacts();
            showToast("Contacts refreshed.");
            window.setTimeout(function () { btn.className = "bottom-opt-btn"; }, 650);
        });

        $("btnGrantPerm").addEventListener("click", function () {
            if (window.AndroidContacts) AndroidContacts.requestPermissions();
        });

        $("favOnlyToggle").addEventListener("change", function () {
            setFilter(this.checked ? "starred" : "all");
        });

        $("btnQuickNew").addEventListener("click", function () {
            resetContactForm();
            switchTab("tab-add");
            $("inputFirstName").focus();
        });

        $("searchInput").addEventListener("input", function () {
            searchQuery = this.value || "";
            $("btnClearSearch").style.display = searchQuery ? "inline-block" : "none";
            renderContactsList();
        });

        $("btnClearSearch").addEventListener("click", function () {
            $("searchInput").value = "";
            searchQuery = "";
            this.style.display = "none";
            renderContactsList();
        });

        var filterChips = document.querySelectorAll(".filter-chip");
        for (var j = 0; j < filterChips.length; j++) {
            filterChips[j].addEventListener("click", function () {
                setFilter(this.getAttribute("data-filter"));
            });
        }

        $("contactForm").addEventListener("submit", function (ev) {
            ev.preventDefault();
            submitContactForm();
        });
        $("btnResetForm").addEventListener("click", resetContactForm);
        $("btnCancelEdit").addEventListener("click", function () {
            resetContactForm();
            switchTab("tab-contacts");
        });

        $("btnDetailStar").addEventListener("click", function () {
            if (activeDetailContact) toggleStar(activeDetailContact.id, !activeDetailContact.starred);
        });
        $("btnDetailEdit").addEventListener("click", function () {
            if (activeDetailContact) startEditContact(activeDetailContact);
        });
        $("btnDetailShare").addEventListener("click", function () {
            if (activeDetailContact && window.AndroidContacts) {
                AndroidContacts.shareContactVcf(activeDetailContact.id, activeDetailContact.displayName);
            }
        });
        $("btnDetailDelete").addEventListener("click", function () {
            if (!activeDetailContact) return;
            pendingDeleteId = activeDetailContact.id;
            $("confirmMessage").textContent = "Delete \"" + (activeDetailContact.displayName || "this contact") + "\" from your phone?";
            openModal("confirmModal");
        });
        $("btnConfirmOk").addEventListener("click", function () {
            if (pendingDeleteId > 0 && window.AndroidContacts) {
                if (AndroidContacts.deleteContact(pendingDeleteId)) {
                    closeModal("confirmModal");
                    closeModal("detailModal");
                    refreshContacts();
                    showToast("Contact deleted.");
                }
            }
            pendingDeleteId = -1;
        });

        $("btnExportVcf").addEventListener("click", function () {
            if (window.AndroidContacts) AndroidContacts.exportAllVcf();
        });
        $("btnImportVcf").addEventListener("click", function () {
            if (window.AndroidContacts) AndroidContacts.importVcf();
        });
        $("btnScanDuplicates").addEventListener("click", scanDuplicates);

        $("themeHex").addEventListener("input", function () {
            var hex = validHex(this.value);
            $("themeError").textContent = hex ? "" : "Enter a valid HEX color, such as #7B8CFF.";
            if (hex) $("themePreview").style.backgroundColor = hex;
        });
        $("btnThemeApply").addEventListener("click", function () {
            if (!applyTheme($("themeHex").value, true)) {
                $("themeError").textContent = "Enter a valid HEX color, such as #7B8CFF.";
                return;
            }
            closeModal("themeModal");
            showToast("Theme color saved.");
        });
        $("btnThemeReset").addEventListener("click", function () {
            applyTheme(DEFAULT_THEME, true);
            $("themeError").textContent = "";
            showToast("Default color restored.");
        });

        $("selectCryptoCoin").addEventListener("change", updateCryptoDisplay);
        $("btnCopyCryptoAddress").addEventListener("click", function () {
            if (window.AndroidContacts) AndroidContacts.copyText($("cryptoAddressDisplay").textContent);
            showToast("Support address copied.");
        });
        $("btnVisitRepo").addEventListener("click", function () {
            if (window.AndroidContacts) AndroidContacts.openRepository();
        });

        var closeBtns = document.querySelectorAll("[data-close]");
        for (var c = 0; c < closeBtns.length; c++) {
            closeBtns[c].addEventListener("click", function () {
                closeModal(this.getAttribute("data-close"));
            });
        }
        var overlays = document.querySelectorAll(".modal-overlay");
        for (var o = 0; o < overlays.length; o++) {
            overlays[o].addEventListener("click", function (ev) {
                if (ev.target === this) this.style.display = "none";
            });
        }
        document.addEventListener("keydown", function (ev) {
            if (ev.key === "Escape") closeAllModals();
        });
    }

    window.refreshContacts = refreshContacts;
    window.onNativeVcfExported = function (ok, msg) {
        showToast(msg || (ok ? "Contacts exported." : "Export failed."));
    };
    window.onNativeVcfImported = function (count, err) {
        if (count >= 0) {
            refreshContacts();
            showToast("Imported " + count + " contact(s).");
        } else {
            showToast("Import failed: " + (err || "invalid file"));
        }
    };
    window.nativeReady = function (nativeTheme) {
        bindEvents();
        var savedTheme = nativeTheme || DEFAULT_THEME;
        try { savedTheme = localStorage.getItem("uniqueSelectContacts.theme") || savedTheme; } catch (ignored) {}
        applyTheme(savedTheme, false);
        updateCryptoDisplay();
        refreshContacts();
    };
})();
