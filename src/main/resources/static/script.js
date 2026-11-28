/* =============================================
   Grand Hotel — script.js
   ============================================= */

function parseLocalDate(dateStr) {
    if (!dateStr || typeof dateStr !== 'string') return null;
    const parts = dateStr.split('-').map(Number);
    if (parts.length !== 3 || parts.some(Number.isNaN)) return null;
    return new Date(parts[0], parts[1] - 1, parts[2]);
}

function formatLocalDate(date) {
    const year = date.getFullYear();
    const month = String(date.getMonth() + 1).padStart(2, '0');
    const day = String(date.getDate()).padStart(2, '0');
    return year + '-' + month + '-' + day;
}

// ── Price Calculator ──────────────────────────
function calculatePrice() {
    const checkInInput  = document.getElementById('check_in');
    const checkOutInput = document.getElementById('check_out');
    const roomSelect    = document.getElementById('room_id');
    const priceBox      = document.getElementById('price-estimate-box');
    const calculatedPriceSpan = document.getElementById('calculated_price');
    const daysCountSpan = document.getElementById('days_count');
    const submitBtn     = document.getElementById('submitBtn');
    const dateErrorMsg  = document.getElementById('date-error-msg');

    if (dateErrorMsg) {
        dateErrorMsg.hidden = true;
        dateErrorMsg.textContent = '';
    }

    if (checkInInput && checkInInput.value && checkOutInput && checkOutInput.value) {
        const checkIn  = parseLocalDate(checkInInput.value);
        const checkOut = parseLocalDate(checkOutInput.value);

        if (checkIn && checkOut && checkOut <= checkIn) {
            if (dateErrorMsg) {
                dateErrorMsg.textContent = 'Check-out date must be after the check-in date.';
                dateErrorMsg.hidden = false;
            }
            checkOutInput.value = '';
            if (priceBox) priceBox.style.display = 'none';
            if (submitBtn) submitBtn.disabled = true;
            return;
        }

        if (roomSelect && roomSelect.value && checkIn && checkOut) {
            const diffTime = checkOut - checkIn;
            const diffDays = Math.round(diffTime / (1000 * 60 * 60 * 24));
            const selectedOption = roomSelect.options[roomSelect.selectedIndex];
            const pricePerNight = parseFloat(selectedOption.getAttribute('data-price'));

            if (!Number.isNaN(pricePerNight) && diffDays > 0) {
                const totalPrice = diffDays * pricePerNight;
                if (daysCountSpan) daysCountSpan.textContent = diffDays;
                if (calculatedPriceSpan) calculatedPriceSpan.textContent = totalPrice.toFixed(2);
                if (priceBox) priceBox.style.display = 'block';
                if (submitBtn) submitBtn.disabled = false;
                return;
            }
        }
    }

    if (priceBox) priceBox.style.display = 'none';
    if (submitBtn && roomSelect) {
        submitBtn.disabled = false;
    }
}

document.addEventListener('DOMContentLoaded', function () {
    // ── Date Constraints ──────────────────────────
    const checkInInput  = document.getElementById('check_in');
    const checkOutInput = document.getElementById('check_out');

    if (checkInInput && checkOutInput) {
        const today = formatLocalDate(new Date());
        checkInInput.setAttribute('min', today);
        checkOutInput.setAttribute('min', today);

        checkInInput.addEventListener('change', function () {
            const inDate = parseLocalDate(checkInInput.value);
            if (inDate) {
                const nextDay = new Date(inDate.getFullYear(), inDate.getMonth(), inDate.getDate() + 1);
                checkOutInput.setAttribute('min', formatLocalDate(nextDay));
                if (checkOutInput.value && checkOutInput.value < checkOutInput.min) {
                    checkOutInput.value = '';
                }
            }
            calculatePrice();
        });

        calculatePrice();
    }

    // ── Room Filter Pills ─────────────────────────
    const filterPills = document.querySelectorAll('.room-filters .filter-pill');
    const roomCards = document.querySelectorAll('#roomGrid .room-card');
    const noFilterMatches = document.getElementById('noFilterMatches');

    if (filterPills.length > 0 && roomCards.length > 0) {
        filterPills.forEach(function (pill) {
            pill.addEventListener('click', function () {
                const filter = pill.getAttribute('data-filter');
                filterPills.forEach(function (btn) { btn.classList.remove('is-active'); });
                pill.classList.add('is-active');

                let visibleCount = 0;
                roomCards.forEach(function (card) {
                    const type = card.getAttribute('data-type');
                    const status = card.getAttribute('data-status');
                    const matches = filter === 'all'
                        || (filter === 'Available' && status === 'Available')
                        || type === filter;
                    card.style.display = matches ? '' : 'none';
                    if (matches) visibleCount++;
                });

                if (noFilterMatches) {
                    noFilterMatches.style.display = visibleCount === 0 ? 'block' : 'none';
                }
            });
        });
    }

    // ── Auto-dismiss Alerts after 5 s ─────────────
    document.querySelectorAll('.alert').forEach(function (alertEl) {
        if (alertEl.closest('.form-group')) return; // keep inline warnings visible
        setTimeout(function () {
            alertEl.style.transition = 'opacity 0.5s ease';
            alertEl.style.opacity = '0';
            setTimeout(function () { alertEl.style.display = 'none'; }, 550);
        }, 5500);
    });

    // ── Mobile Nav Toggle ─────────────────────────
    const navToggle = document.getElementById('navToggle');
    const navLinks  = document.getElementById('navLinks');
    if (navToggle && navLinks) {
        const closeNav = function () {
            navLinks.classList.remove('open');
            navToggle.setAttribute('aria-expanded', 'false');
        };

        navToggle.setAttribute('aria-expanded', 'false');
        navToggle.addEventListener('click', function (e) {
            e.stopPropagation();
            const isOpen = navLinks.classList.toggle('open');
            navToggle.setAttribute('aria-expanded', String(isOpen));
        });

        navLinks.querySelectorAll('a').forEach(function (link) {
            link.addEventListener('click', closeNav);
        });

        document.addEventListener('click', function (e) {
            if (navLinks.classList.contains('open') && !navLinks.contains(e.target) && !navToggle.contains(e.target)) {
                closeNav();
            }
        });

        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' && navLinks.classList.contains('open')) {
                closeNav();
            }
        });
    }

    // ── Active Nav Highlight ──────────────────────
    const currentPath = window.location.pathname;
    document.querySelectorAll('.nav-links a').forEach(function (link) {
        const href = link.getAttribute('href');
        if (href && (href === currentPath || (href !== '/' && currentPath.startsWith(href)))) {
            link.classList.add('is-current');
        }
    });

    // ── Safe Fade-in Support ──────────────────────
    document.querySelectorAll('.fade-in').forEach(function (el) {
        el.classList.add('visible');
    });
});
