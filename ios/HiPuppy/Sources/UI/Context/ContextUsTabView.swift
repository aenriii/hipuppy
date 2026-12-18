import SwiftUI

public struct ContextUsTabView: View {
    @Environment(\.hiPuppyColors) private var colors

    let snapshot: ContextSnapshot
    let contextRepository: ContextRepository
    let myAccountId: String?
    let onReload: () async -> Void
    let onLeftContext: () -> Void

    @State private var statusMessage: String?
    @State private var errorMessage: String?

    // Meta editor state
    @State private var pointsName: String = ""
    @State private var pointsNameOne: String = ""
    @State private var pointsGlyph: String = ""
    @State private var petName: String = ""
    @State private var domTitle: String = ""
    @State private var praise: String = ""
    @State private var subSpeciesKind: String = "puppy"
    @State private var customSpecies: String = ""
    @State private var timezone: String = ""

    // Limits state
    @State private var hardLimits: [String] = []
    @State private var softLimits: [String] = []
    @State private var limitsNotes: String = ""
    @State private var newHard: String = ""
    @State private var newSoft: String = ""

    // Check-in state
    @State private var selectedMood: Mood?
    @State private var checkinNote: String = ""

    // Dialogs & sheets
    @State private var showPauseAlert: Bool = false
    @State private var showLeaveAlert: Bool = false
    @State private var showSafetySheet: Bool = false
    @State private var safetyNumberText: String = "—"
    @State private var showReportSheet: Bool = false

    public init(
        snapshot: ContextSnapshot,
        contextRepository: ContextRepository,
        myAccountId: String?,
        onReload: @escaping () async -> Void,
        onLeftContext: @escaping () -> Void
    ) {
        self.snapshot = snapshot
        self.contextRepository = contextRepository
        self.myAccountId = myAccountId
        self.onReload = onReload
        self.onLeftContext = onLeftContext
    }

    public var body: some View {
        let ctx = snapshot.context
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                ErrorBanner(errorMessage)
                StatusBanner(statusMessage)

                checkInsCard(ctx: ctx)
                limitsCard(ctx: ctx)
                metaCard(ctx: ctx)
                safetyAndActionsCard(ctx: ctx)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .background(colors.background)
        .refreshable {
            await onReload()
        }
        .onAppear {
            syncFieldsFromSnapshot()
        }
        .onChange(of: snapshot) { _, _ in
            syncFieldsFromSnapshot()
        }
        .alert(L10n.text("pause.title"), isPresented: $showPauseAlert) {
            Button(L10n.text("pause.action")) {
                Task {
                    do {
                        try await contextRepository.pauseContext(contextId: ctx.id)
                        await onReload()
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) {}
        } message: {
            Text(L10n.text("pause.body"))
        }
        .alert(L10n.text("leave.title"), isPresented: $showLeaveAlert) {
            Button(L10n.text("leave.confirm"), role: .destructive) {
                Task {
                    do {
                        try await contextRepository.leaveContext(contextId: ctx.id)
                        onLeftContext()
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) {}
        } message: {
            Text(L10n.text("leave.body"))
        }
        .sheet(isPresented: $showSafetySheet) {
            safetyNumberSheet(partnerUsername: ctx.partner?.username ?? "?")
                .presentationDetents([.medium])
        }
        .sheet(isPresented: $showReportSheet) {
            ReportPartnerSheet(partnerUsername: ctx.partner?.username ?? "?") { category, includeHistory, note in
                try await contextRepository.submitReport(
                    snapshot: snapshot,
                    category: category,
                    includeRecentHistory: includeHistory,
                    extraNote: note
                )
                showReportSheet = false
                statusMessage = L10n.text("report.sent")
            }
        }
    }

    private func syncFieldsFromSnapshot() {
        pointsName = snapshot.meta.pointsName ?? ""
        pointsNameOne = snapshot.meta.pointsNameOne ?? ""
        pointsGlyph = snapshot.meta.pointsGlyph ?? ""
        petName = snapshot.meta.petName ?? ""
        domTitle = snapshot.meta.domTitle ?? ""
        praise = snapshot.meta.praise ?? ""
        subSpeciesKind = snapshot.meta.subSpecies.kind
        customSpecies = snapshot.meta.subSpecies.custom ?? ""
        timezone = snapshot.context.tz
        hardLimits = snapshot.limits.hard
        softLimits = snapshot.limits.soft
        limitsNotes = snapshot.limits.notes ?? ""
    }

    // MARK: - Check-ins Card

    private func checkInsCard(ctx: ContextOut) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L10n.text("checkin.title"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)
            Text(L10n.text("checkin.body"))
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)

            FlowLayout(spacing: 8) {
                ForEach(Mood.allCases, id: \.self) { mood in
                    SelectableChip(
                        L10n.text(mood.localizationKey),
                        selected: selectedMood == mood
                    ) {
                        selectedMood = mood
                    }
                }
            }

            TextField(L10n.text("checkin.note"), text: $checkinNote, axis: .vertical)
                .lineLimit(1...3)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            Button {
                guard let mood = selectedMood else { return }
                let noteCopy = checkinNote
                Task {
                    errorMessage = nil
                    do {
                        try await contextRepository.addCheckIn(context: ctx, mood: mood, note: noteCopy)
                        selectedMood = nil
                        checkinNote = ""
                        statusMessage = L10n.text("checkin.sent")
                        await onReload()
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            } label: {
                Text(L10n.text("common.done"))
                    .font(.headline)
            }
            .buttonStyle(.glassProminent)
            .disabled(selectedMood == nil)

            if !snapshot.checkins.isEmpty {
                Divider().padding(.vertical, 2)
                ForEach(Array(snapshot.checkins.prefix(5))) { ci in
                    let isMine = ci.raw.accountId == myAccountId
                    let partnerName = ctx.partner?.username ?? "?"
                    let moodStr = L10n.text(ci.body.mood.localizationKey)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(isMine ? moodStr : L10n.checkinPartner(username: partnerName, mood: moodStr))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(colors.onSurface)
                        if let note = ci.body.note, !note.isEmpty {
                            Text(note)
                                .font(.subheadline)
                                .foregroundStyle(colors.onSurfaceVariant)
                        }
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                }
            }
        }
        .themedCard()
    }

    // MARK: - Limits Card

    private func limitsCard(ctx: ContextOut) -> some View {
        let hasUnacked = ctx.limitsVersion > ctx.limitsAckVersion && ctx.limitsVersion > 0

        return VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(L10n.text("limits.title"))
                    .font(.title3.bold())
                    .foregroundStyle(colors.onSurface)
                Spacer()
                if ctx.limitsVersion > 0 && !hasUnacked {
                    Label(L10n.text("limits.acked"), systemImage: "checkmark.circle.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(colors.onSuccess)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Capsule().fill(colors.success))
                }
            }

            Text(
                ctx.isSub
                    ? L10n.limitsBodySub(title: DisplayHelpers.domTitleLabel(snapshot.meta))
                    : L10n.text("limits.body_dom")
            )
            .font(.subheadline)
            .foregroundStyle(colors.onSurfaceVariant)

            if hasUnacked && ctx.isDom {
                HStack(spacing: 12) {
                    Text(L10n.text("limits.unacked"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.onWarning)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button(L10n.text("limits.ack")) {
                        Task {
                            do {
                                try await contextRepository.ackLimits(contextId: ctx.id, version: ctx.limitsVersion)
                                await onReload()
                            } catch {
                                errorMessage = ErrorMapper.message(for: error)
                            }
                        }
                    }
                    .buttonStyle(.glassProminent)
                }
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(colors.warning))
            }

            Text(L10n.text("limits.hard"))
                .font(.headline)
                .foregroundStyle(colors.onSurface)

            FlowLayout(spacing: 8) {
                ForEach(hardLimits, id: \.self) { item in
                    SelectableChip(item, selected: true, removable: ctx.isSub) {
                        if ctx.isSub { hardLimits.removeAll { $0 == item } }
                    }
                }
            }

            if ctx.isSub {
                HStack(spacing: 8) {
                    TextField(L10n.text("limits.add"), text: $newHard)
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                    Button {
                        let trimmed = newHard.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmed.isEmpty {
                            hardLimits.append(trimmed)
                            newHard = ""
                        }
                    } label: {
                        Image(systemName: "plus")
                    }
                    .buttonStyle(.glass)
                    .disabled(newHard.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }

            Text(L10n.text("limits.soft"))
                .font(.headline)
                .foregroundStyle(colors.onSurface)

            FlowLayout(spacing: 8) {
                ForEach(softLimits, id: \.self) { item in
                    SelectableChip(item, selected: false, removable: ctx.isSub) {
                        if ctx.isSub { softLimits.removeAll { $0 == item } }
                    }
                }
            }

            if ctx.isSub {
                HStack(spacing: 8) {
                    TextField(L10n.text("limits.add"), text: $newSoft)
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                    Button {
                        let trimmed = newSoft.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmed.isEmpty {
                            softLimits.append(trimmed)
                            newSoft = ""
                        }
                    } label: {
                        Image(systemName: "plus")
                    }
                    .buttonStyle(.glass)
                    .disabled(newSoft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }

                TextField(L10n.text("limits.notes"), text: $limitsNotes, axis: .vertical)
                    .lineLimit(2...4)
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))

                Button(L10n.text("common.save")) {
                    let h = hardLimits
                    let s = softLimits
                    let n = limitsNotes.trimmingCharacters(in: .whitespacesAndNewlines)
                    let optNotes = n.isEmpty ? nil : n
                    Task {
                        errorMessage = nil
                        do {
                            _ = try await contextRepository.updateLimits(contextId: ctx.id) { cur in
                                var copy = cur
                                copy.v = 1
                                copy.hard = h
                                copy.soft = s
                                copy.notes = optNotes
                                return copy
                            }
                            statusMessage = L10n.text("limits.saved")
                            await onReload()
                        } catch {
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
                .buttonStyle(.glassProminent)
            } else if let notes = snapshot.limits.notes, !notes.isEmpty {
                Text(notes)
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
            }
        }
        .themedCard()
    }

    // MARK: - Meta Card ("how we play")

    private func metaCard(ctx: ContextOut) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L10n.text("meta.title"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)

            labeledField(L10n.text("meta.points_name"), placeholder: L10n.text("context.points_default"), text: $pointsName)
            labeledField(L10n.text("meta.points_name_one"), placeholder: L10n.text("context.points_default_one"), text: $pointsNameOne)
            labeledField(L10n.text("meta.points_glyph"), placeholder: "🦴", text: $pointsGlyph)
                .onChange(of: pointsGlyph) { _, val in
                    if val.count > 4 { pointsGlyph = String(val.prefix(4)) }
                }
            labeledField(L10n.text("meta.pet_name"), placeholder: L10n.text("claim.pet_default"), text: $petName)
            labeledField(L10n.text("meta.dom_title"), placeholder: L10n.text("meta.dom_default"), text: $domTitle)
            labeledField(L10n.text("meta.praise"), placeholder: L10n.claimPraiseDefault(pet: "{pet}"), text: $praise)
            Text(L10n.metaPraiseHint(pet: "{pet}"))
                .font(.caption)
                .foregroundStyle(colors.onSurfaceVariant)

            Text(L10n.text("meta.species"))
                .font(.headline)
                .foregroundStyle(colors.onSurface)

            FlowLayout(spacing: 8) {
                ForEach(Species.builtinKinds + ["custom"], id: \.self) { kind in
                    let sp = kind == "custom" ? Species.custom(customSpecies) : Species(kind: kind)
                    SelectableChip(DisplayHelpers.speciesLabel(sp), selected: subSpeciesKind == kind) {
                        subSpeciesKind = kind
                    }
                }
            }

            if subSpeciesKind == "custom" {
                labeledField(L10n.text("species.custom"), placeholder: L10n.text("species.custom"), text: $customSpecies)
            }

            if ctx.isDom {
                labeledField(L10n.text("meta.timezone"), placeholder: L10n.text("meta.tz_hint"), text: $timezone)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
            }

            Button(L10n.text("common.save")) {
                let pName = pointsName.trimmingCharacters(in: .whitespacesAndNewlines)
                let pNameOne = pointsNameOne.trimmingCharacters(in: .whitespacesAndNewlines)
                let pGlyph = pointsGlyph.trimmingCharacters(in: .whitespacesAndNewlines)
                let pPet = petName.trimmingCharacters(in: .whitespacesAndNewlines)
                let pDom = domTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                let pPraise = praise.trimmingCharacters(in: .whitespacesAndNewlines)
                let newSpecies = subSpeciesKind == "custom"
                    ? Species.custom(customSpecies.trimmingCharacters(in: .whitespacesAndNewlines))
                    : Species(kind: subSpeciesKind)
                let newTz = timezone.trimmingCharacters(in: .whitespacesAndNewlines)

                Task {
                    errorMessage = nil
                    do {
                        _ = try await contextRepository.updateMeta(contextId: ctx.id) { cur in
                            var copy = cur
                            copy.v = 1
                            copy.pointsName = pName.isEmpty ? nil : pName
                            copy.pointsNameOne = pNameOne.isEmpty ? nil : pNameOne
                            copy.pointsGlyph = pGlyph.isEmpty ? nil : pGlyph
                            copy.petName = pPet.isEmpty ? nil : pPet
                            copy.domTitle = pDom.isEmpty ? nil : pDom
                            copy.praise = pPraise.isEmpty ? nil : pPraise
                            copy.subSpecies = newSpecies
                            return copy
                        }
                        if ctx.isDom && !newTz.isEmpty && newTz != ctx.tz {
                            try await contextRepository.updateTimezone(contextId: ctx.id, tz: newTz)
                        }
                        statusMessage = L10n.text("meta.saved")
                        await onReload()
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            }
            .buttonStyle(.glassProminent)
        }
        .themedCard()
    }

    private func labeledField(_ label: String, placeholder: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundStyle(colors.onSurfaceVariant)
            TextField(placeholder, text: text)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
        }
    }

    // MARK: - Safety, Pause/Resume, Report, Leave

    private func safetyAndActionsCard(ctx: ContextOut) -> some View {
        GlassEffectContainer(spacing: 12) {
            VStack(spacing: 10) {
                if ctx.isPaused {
                    Button {
                        Task {
                            do {
                                try await contextRepository.resumeContext(contextId: ctx.id)
                                await onReload()
                            } catch {
                                errorMessage = ErrorMapper.message(for: error)
                            }
                        }
                    } label: {
                        Label(L10n.text("pause.resume"), systemImage: "play.circle.fill")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glassProminent)
                } else {
                    Button {
                        showPauseAlert = true
                    } label: {
                        Label(L10n.text("pause.action"), systemImage: "pause.circle.fill")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)
                }

                if !ctx.isSolo {
                    Button {
                        Task {
                            safetyNumberText = await contextRepository.computeSafetyNumber(context: ctx) ?? "—"
                            showSafetySheet = true
                        }
                    } label: {
                        Label(L10n.text("safety.title"), systemImage: "checkmark.shield.fill")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)

                    Button {
                        showReportSheet = true
                    } label: {
                        Label(L10n.text("report.action"), systemImage: "flag.fill")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)
                }

                Button(role: .destructive) {
                    showLeaveAlert = true
                } label: {
                    Label(L10n.text("leave.action"), systemImage: "rectangle.portrait.and.arrow.right")
                        .font(.headline)
                        .foregroundStyle(colors.error)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glass)
            }
        }
        .themedCard()
    }

    private func safetyNumberSheet(partnerUsername: String) -> some View {
        NavigationStack {
            VStack(spacing: 18) {
                Image(systemName: "lock.shield.fill")
                    .font(.largeTitle)
                    .foregroundStyle(colors.primary)
                Text(L10n.text("safety.title"))
                    .font(.title2.bold())
                    .foregroundStyle(colors.onBackground)
                Text(L10n.safetyBody(username: partnerUsername))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
                    .multilineTextAlignment(.center)

                Text(safetyNumberText)
                    .font(.system(.title3, design: .monospaced).weight(.semibold))
                    .foregroundStyle(colors.onSurface)
                    .multilineTextAlignment(.center)
                    .textSelection(.enabled)
                    .padding(16)
                    .frame(maxWidth: .infinity)
                    .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(colors.surfaceContainerHigh))

                Spacer()

                Button {
                    showSafetySheet = false
                } label: {
                    Text(L10n.text("safety.match"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                }
                .buttonStyle(.glassProminent)
            }
            .padding(24)
            .background(colors.background.ignoresSafeArea())
        }
    }
}

private struct ReportPartnerSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let partnerUsername: String
    let onSubmit: (String, Bool, String?) async throws -> Void

    private let categories: [(key: String, l10n: String)] = [
        ("harassment", "report.category_harassment"),
        ("underage", "report.category_underage"),
        ("non_consensual", "report.category_non_consensual"),
        ("spam", "report.category_spam"),
        ("impersonation", "report.category_impersonation"),
        ("illegal", "report.category_illegal"),
        ("other", "report.category_other"),
    ]

    @State private var selectedCategory: String = "harassment"
    @State private var includeHistory: Bool = true
    @State private var note: String = ""
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(L10n.text("report.body"))
                        .font(.subheadline)
                        .foregroundStyle(colors.onSurfaceVariant)

                    FlowLayout(spacing: 8) {
                        ForEach(categories, id: \.key) { cat in
                            SelectableChip(L10n.text(cat.l10n), selected: selectedCategory == cat.key) {
                                selectedCategory = cat.key
                            }
                        }
                    }

                    Toggle(L10n.text("report.include"), isOn: $includeHistory)
                        .tint(colors.primary)

                    TextField(L10n.text("common.optional"), text: $note, axis: .vertical)
                        .lineLimit(2...4)
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))

                    ErrorBanner(errorMessage)

                    Button {
                        Task {
                            busy = true
                            errorMessage = nil
                            do {
                                try await onSubmit(selectedCategory, includeHistory, note)
                            } catch {
                                busy = false
                                errorMessage = ErrorMapper.message(for: error)
                            }
                        }
                    } label: {
                        Text(L10n.text("report.action"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(busy)
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(L10n.reportTitle(username: partnerUsername))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
        }
    }
}
