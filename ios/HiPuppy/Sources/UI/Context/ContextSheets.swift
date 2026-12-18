import PhotosUI
import SwiftUI
import UIKit

// MARK: - Claim Action Sheet (with PhotosPicker + Camera + EXIF-stripped ImageIO)

public struct ClaimActionSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let action: DecryptedAction
    let onSubmit: (String?, Data?) async throws -> Void

    @State private var note: String = ""
    @State private var selectedPhotoItem: PhotosPickerItem?
    @State private var photoData: Data?
    @State private var showCamera: Bool = false
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    public var body: some View {
        let proofMode = action.raw.rule.proof
        let canSubmit = proofMode != .required || photoData != nil

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(action.body.title)
                        .font(.title3.bold())
                        .foregroundStyle(colors.primary)

                    TextField(L10n.text("claim.note"), text: $note, axis: .vertical)
                        .lineLimit(2...4)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    if proofMode != .none {
                        if proofMode == .required {
                            Text(L10n.text("claim.photo_required"))
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(colors.primary)
                        }
                        Text(L10n.text("claim.photo_private"))
                            .font(.footnote)
                            .foregroundStyle(colors.onSurfaceVariant)

                        if let data = photoData, let uiImage = UIImage(data: data) {
                            ZStack(alignment: .topTrailing) {
                                Image(uiImage: uiImage)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 220)
                                    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

                                Button {
                                    photoData = nil
                                    selectedPhotoItem = nil
                                } label: {
                                    Image(systemName: "xmark")
                                        .font(.caption.weight(.bold))
                                        .padding(8)
                                }
                                .buttonStyle(.glass)
                                .padding(10)
                                .accessibilityLabel(L10n.text("claim.remove_photo"))
                            }
                        } else {
                            GlassEffectContainer(spacing: 10) {
                                HStack(spacing: 10) {
                                    PhotosPicker(selection: $selectedPhotoItem, matching: .images) {
                                        Label(L10n.text("claim.choose_photo"), systemImage: "photo.on.rectangle")
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 8)
                                    }
                                    .buttonStyle(.glass)
                                    .disabled(busy)

                                    if CameraPickerView.isCameraAvailable {
                                        Button {
                                            showCamera = true
                                        } label: {
                                            Label(L10n.text("claim.take_photo"), systemImage: "camera.fill")
                                                .frame(maxWidth: .infinity)
                                                .padding(.vertical, 8)
                                        }
                                        .buttonStyle(.glass)
                                        .disabled(busy)
                                    }
                                }
                            }
                        }
                    }

                    ErrorBanner(errorMessage)

                    if busy {
                        CuteProgressCard(photoData != nil ? L10n.text("claim.uploading") : L10n.text("common.loading"))
                    } else {
                        Button {
                            Task {
                                busy = true
                                errorMessage = nil
                                do {
                                    try await onSubmit(note, photoData)
                                } catch {
                                    busy = false
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        } label: {
                            Text(L10n.text("claim.submit"))
                                .font(.headline)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(!canSubmit)
                    }
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(L10n.text("claim.title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
            .onChange(of: selectedPhotoItem) { _, newItem in
                guard let newItem else { return }
                Task {
                    await processPickedItem(newItem)
                }
            }
            .fullScreenCover(isPresented: $showCamera) {
                CameraPickerView { rawData in
                    showCamera = false
                    if let rawData {
                        Task { await sanitizeRawImage(rawData) }
                    }
                }
                .ignoresSafeArea()
            }
        }
    }

    private func processPickedItem(_ item: PhotosPickerItem) async {
        busy = true
        errorMessage = nil
        do {
            guard let rawData = try await item.loadTransferable(type: Data.self) else {
                busy = false
                return
            }
            await sanitizeRawImage(rawData)
        } catch {
            busy = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func sanitizeRawImage(_ rawData: Data) async {
        busy = true
        errorMessage = nil
        do {
            let maxBytes = blobMaxBytes()
            let clean = try await Task.detached(priority: .userInitiated) {
                try ImageSanitizer.prepareProofPhoto(rawData: rawData, maxBytes: maxBytes)
            }.value
            photoData = clean
            busy = false
        } catch {
            busy = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}

// MARK: - Praise Moment Sheet

public struct PraiseMomentSheet: View {
    @Environment(\.hiPuppyColors) private var colors

    let meta: ContextMetaPayload
    let pointsDelta: Int
    let onDismiss: () -> Void

    @State private var popped: Bool = false

    public var body: some View {
        let pet = DisplayHelpers.petNameLabel(meta)
        let praiseText: String = if let tmpl = meta.praise, !tmpl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            tmpl.replacingOccurrences(of: "{pet}", with: pet)
        } else {
            L10n.claimPraiseDefault(pet: pet)
        }
        let ptsName = DisplayHelpers.pointsLabel(meta, count: Int64(pointsDelta))
        let deltaText = pointsDelta >= 0
            ? L10n.claimPointsGained(count: pointsDelta, points: ptsName)
            : L10n.claimPointsLost(count: abs(pointsDelta), points: ptsName)

        VStack(spacing: 18) {
            Spacer()
            Image(systemName: "sparkles")
                .font(.system(size: 52))
                .foregroundStyle(colors.points)

            Text(praiseText)
                .font(.largeTitle.bold())
                .foregroundStyle(colors.onPrimaryContainer)
                .multilineTextAlignment(.center)

            if pointsDelta != 0 {
                Text(deltaText)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(colors.points)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .liquidGlassBadge(cornerRadius: 16)
            }

            Spacer()

            Button(action: onDismiss) {
                Text(L10n.text("common.done"))
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.glassProminent)
        }
        .padding(28)
        .scaleEffect(popped ? 1.0 : 0.78)
        .animation(.spring(response: 0.45, dampingFraction: 0.62), value: popped)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(colors.primaryContainer.ignoresSafeArea())
        .onAppear { popped = true }
    }
}

// MARK: - Action Editor Sheet (with live RuleValidator)

public struct ActionEditorSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let existing: DecryptedAction?
    let onSave: (ActionRule, ActionBodyPayload, Bool) async throws -> Void
    let onDelete: (() async throws -> Void)?

    @State private var title: String
    @State private var descriptionText: String
    @State private var icon: String
    @State private var active: Bool
    @State private var periodKind: String
    @State private var weekStart: WeekStart
    @State private var everyN: String
    @State private var anchorDate: String
    @State private var goalKind: String
    @State private var goalCount: String
    @State private var perCompletion: String
    @State private var periodSuccess: String
    @State private var periodFail: String
    @State private var capPerPeriod: String
    @State private var proof: ProofRequirement
    @State private var marker: Marker
    @State private var reminders: [String]
    @State private var newReminderTime: String = ""

    @State private var busy: Bool = false
    @State private var errorMessage: String?
    @State private var showDeleteConfirm: Bool = false

    public init(
        existing: DecryptedAction?,
        onSave: @escaping (ActionRule, ActionBodyPayload, Bool) async throws -> Void,
        onDelete: (() async throws -> Void)? = nil
    ) {
        self.existing = existing
        self.onSave = onSave
        self.onDelete = onDelete

        let rule = existing?.raw.rule ?? ActionRule(period: .daily, goal: .atLeast(1), perCompletion: 1)
        _title = State(initialValue: existing?.body.title ?? "")
        _descriptionText = State(initialValue: existing?.body.description ?? "")
        _icon = State(initialValue: existing?.body.icon ?? "pets")
        _active = State(initialValue: existing?.raw.active ?? true)

        switch rule.period {
        case .none:
            _periodKind = State(initialValue: "none")
            _weekStart = State(initialValue: .monday)
            _everyN = State(initialValue: "3")
            _anchorDate = State(initialValue: Self.todayISO())
        case .daily:
            _periodKind = State(initialValue: "daily")
            _weekStart = State(initialValue: .monday)
            _everyN = State(initialValue: "3")
            _anchorDate = State(initialValue: Self.todayISO())
        case .weekly(let ws):
            _periodKind = State(initialValue: "weekly")
            _weekStart = State(initialValue: ws)
            _everyN = State(initialValue: "3")
            _anchorDate = State(initialValue: Self.todayISO())
        case .monthly:
            _periodKind = State(initialValue: "monthly")
            _weekStart = State(initialValue: .monday)
            _everyN = State(initialValue: "3")
            _anchorDate = State(initialValue: Self.todayISO())
        case .everyNDays(let n, let anchor):
            _periodKind = State(initialValue: "every_n")
            _weekStart = State(initialValue: .monday)
            _everyN = State(initialValue: String(n))
            _anchorDate = State(initialValue: anchor)
        }

        switch rule.goal {
        case .none:
            _goalKind = State(initialValue: "none")
            _goalCount = State(initialValue: "1")
        case .atLeast(let n):
            _goalKind = State(initialValue: "at_least")
            _goalCount = State(initialValue: String(n))
        case .atMost(let n):
            _goalKind = State(initialValue: "at_most")
            _goalCount = State(initialValue: String(n))
        }

        _perCompletion = State(initialValue: String(rule.perCompletion))
        _periodSuccess = State(initialValue: String(rule.periodSuccess))
        _periodFail = State(initialValue: String(rule.periodFail))
        _capPerPeriod = State(initialValue: rule.capPerPeriod.map(String.init) ?? "")
        _proof = State(initialValue: rule.proof)
        _marker = State(initialValue: rule.marker)
        _reminders = State(initialValue: existing?.body.reminders ?? [])
    }

    private static func todayISO() -> String {
        let df = DateFormatter()
        df.calendar = Calendar(identifier: .gregorian)
        df.dateFormat = "yyyy-MM-dd"
        return df.string(from: Date())
    }

    private func buildRule() -> ActionRule {
        let period: Period = switch periodKind {
        case "daily": .daily
        case "weekly": .weekly(weekStart: weekStart)
        case "monthly": .monthly
        case "every_n": .everyNDays(n: Int(everyN) ?? 0, anchor: anchorDate)
        default: .none
        }
        let goal: Goal = switch goalKind {
        case "at_least": .atLeast(Int(goalCount) ?? 0)
        case "at_most": .atMost(Int(goalCount) ?? -1)
        default: .none
        }
        let capTrimmed = capPerPeriod.trimmingCharacters(in: .whitespacesAndNewlines)
        return ActionRule(
            period: period,
            goal: goal,
            perCompletion: Int(perCompletion) ?? 0,
            periodSuccess: goal == .none ? 0 : (Int(periodSuccess) ?? 0),
            periodFail: goal == .none ? 0 : (Int(periodFail) ?? 0),
            capPerPeriod: capTrimmed.isEmpty ? nil : Int(capTrimmed),
            proof: proof,
            marker: marker
        )
    }

    public var body: some View {
        let currentRule = buildRule()
        let validationError = RuleValidator.validateActionRule(currentRule)

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    TextField(L10n.text("action.title_hint"), text: $title)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    TextField(L10n.text("action.description"), text: $descriptionText, axis: .vertical)
                        .lineLimit(2...4)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    // Icon picker
                    Text(L10n.text("action.icon")).font(.headline)
                    FlowLayout(spacing: 8) {
                        ForEach(ActionIcons.all, id: \.name) { item in
                            SelectableChip("", symbol: item.symbol, selected: icon == item.name) {
                                icon = item.name
                            }
                        }
                    }

                    // Period
                    Text(L10n.text("action.schedule")).font(.headline)
                    FlowLayout(spacing: 8) {
                        let periods: [(String, String)] = [
                            ("none", "action.period_none"),
                            ("daily", "action.period_daily"),
                            ("weekly", "action.period_weekly"),
                            ("monthly", "action.period_monthly"),
                            ("every_n", "action.every_n_days"),
                        ]
                        ForEach(periods, id: \.0) { key, l10nKey in
                            SelectableChip(L10n.text(l10nKey), selected: periodKind == key) {
                                periodKind = key
                                if key == "none" { goalKind = "none" }
                            }
                        }
                    }

                    if periodKind == "weekly" {
                        Text(L10n.text("action.week_starts")).font(.subheadline.weight(.semibold))
                        HStack(spacing: 8) {
                            SelectableChip(L10n.text("action.week_monday"), selected: weekStart == .monday) { weekStart = .monday }
                            SelectableChip(L10n.text("action.week_sunday"), selected: weekStart == .sunday) { weekStart = .sunday }
                            SelectableChip(L10n.text("action.week_saturday"), selected: weekStart == .saturday) { weekStart = .saturday }
                        }
                    }

                    if periodKind == "every_n" {
                        numericField(L10n.text("action.every_n_count"), text: $everyN, allowNegative: false, maxLen: 3)
                    }

                    // Goal
                    if periodKind != "none" {
                        Text(L10n.text("action.goal")).font(.headline)
                        FlowLayout(spacing: 8) {
                            SelectableChip(L10n.text("action.goal_none"), selected: goalKind == "none") { goalKind = "none" }
                            SelectableChip(L10n.text("action.goal_at_least"), selected: goalKind == "at_least") { goalKind = "at_least" }
                            SelectableChip(L10n.text("action.goal_at_most"), selected: goalKind == "at_most") { goalKind = "at_most" }
                        }
                        if goalKind != "none" {
                            numericField(L10n.text("action.goal_count"), text: $goalCount, allowNegative: false, maxLen: 4)
                        }
                    }

                    // Points
                    numericField(L10n.text("action.points_each"), text: $perCompletion, allowNegative: true, maxLen: 7)
                    if goalKind != "none" && periodKind != "none" {
                        HStack(spacing: 10) {
                            numericField(L10n.text("action.points_success"), text: $periodSuccess, allowNegative: true, maxLen: 7)
                            numericField(L10n.text("action.points_fail"), text: $periodFail, allowNegative: true, maxLen: 7)
                        }
                    }
                    numericField(L10n.text("action.cap"), placeholder: L10n.text("common.optional"), text: $capPerPeriod, allowNegative: false, maxLen: 4)

                    // Proof
                    Text(L10n.text("action.proof")).font(.headline)
                    FlowLayout(spacing: 8) {
                        SelectableChip(L10n.text("action.proof_none"), selected: proof == .none) { proof = .none }
                        SelectableChip(L10n.text("action.proof_optional"), selected: proof == .optional) { proof = .optional }
                        SelectableChip(L10n.text("action.proof_required"), selected: proof == .required) { proof = .required }
                    }

                    // Marker
                    Text(L10n.text("action.marker")).font(.headline)
                    HStack(spacing: 8) {
                        SelectableChip(L10n.text("action.marker_sub"), selected: marker == .sub) { marker = .sub }
                        SelectableChip(L10n.text("action.marker_dom"), selected: marker == .dom) { marker = .dom }
                        SelectableChip(L10n.text("action.marker_either"), selected: marker == .either) { marker = .either }
                    }

                    // Local reminders ("HH:MM")
                    Text(L10n.text("action.reminders")).font(.headline)
                    Text(L10n.text("action.reminders_hint"))
                        .font(.footnote)
                        .foregroundStyle(colors.onSurfaceVariant)
                    FlowLayout(spacing: 8) {
                        ForEach(reminders, id: \.self) { t in
                            SelectableChip(t, selected: true, removable: true) {
                                reminders.removeAll { $0 == t }
                            }
                        }
                    }
                    HStack(spacing: 8) {
                        TextField("08:30", text: $newReminderTime)
                            .keyboardType(.numbersAndPunctuation)
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                            .onChange(of: newReminderTime) { _, v in
                                if v.count > 5 { newReminderTime = String(v.prefix(5)) }
                            }
                        Button {
                            if let parsed = ReminderManager.parseTime(newReminderTime) {
                                let formatted = ReminderManager.formatTime(hour: parsed.hour, minute: parsed.minute)
                                if !reminders.contains(formatted) { reminders.append(formatted) }
                                newReminderTime = ""
                            }
                        } label: {
                            Image(systemName: "plus")
                        }
                        .buttonStyle(.glass)
                        .disabled(ReminderManager.parseTime(newReminderTime) == nil)
                    }

                    if existing != nullAction {
                        Toggle(L10n.text("action.active"), isOn: $active)
                            .tint(colors.primary)
                    }

                    if let validationError {
                        ErrorBanner(validationError.localizedMessage())
                    }
                    ErrorBanner(errorMessage)

                    HStack(spacing: 12) {
                        if existing != nullAction && onDelete != nil {
                            Button(role: .destructive) {
                                showDeleteConfirm = true
                            } label: {
                                Image(systemName: "trash")
                                    .foregroundStyle(colors.error)
                                    .padding(.vertical, 10)
                                    .padding(.horizontal, 14)
                            }
                            .buttonStyle(.glass)
                            .disabled(busy)
                        }
                        Button {
                            Task {
                                busy = true
                                errorMessage = nil
                                let body = ActionBodyPayload(
                                    v: 1,
                                    title: title.trimmingCharacters(in: .whitespacesAndNewlines),
                                    description: descriptionText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                        ? nil
                                        : descriptionText.trimmingCharacters(in: .whitespacesAndNewlines),
                                    icon: icon,
                                    reminders: reminders
                                )
                                do {
                                    try await onSave(currentRule, body, active)
                                } catch {
                                    busy = false
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        } label: {
                            Text(L10n.text("common.save"))
                                .font(.headline)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(busy || title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || validationError != nil)
                    }
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(existing == nullAction ? L10n.text("action.new") : L10n.text("action.edit"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
            .alert(L10n.text("common.delete"), isPresented: $showDeleteConfirm) {
                Button(L10n.text("common.delete"), role: .destructive) {
                    Task {
                        busy = true
                        do {
                            try await onDelete?()
                        } catch {
                            busy = false
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
                Button(L10n.text("common.cancel"), role: .cancel) {}
            } message: {
                Text(L10n.text("action.delete_confirm"))
            }
        }
    }

    private var nullAction: DecryptedAction? { nil }

    private func numericField(
        _ label: String,
        placeholder: String = "",
        text: Binding<String>,
        allowNegative: Bool,
        maxLen: Int
    ) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundStyle(colors.onSurfaceVariant)
            TextField(placeholder, text: text)
                .keyboardType(allowNegative ? .numbersAndPunctuation : .numberPad)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                .onChange(of: text.wrappedValue) { _, val in
                    let filtered = String(val.filter { $0.isNumber || (allowNegative && $0 == "-") }.prefix(maxLen))
                    if filtered != val { text.wrappedValue = filtered }
                }
        }
    }
}

// MARK: - Action History Sheet (past closed periods)

public struct ActionHistorySheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let action: DecryptedAction
    let contextId: String
    let contextRepository: ContextRepository

    @State private var closes: [ActionCloseOut] = []
    @State private var loading: Bool = true
    @State private var errorMessage: String?

    public var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    ErrorBanner(errorMessage)
                    if loading {
                        ProgressView().tint(colors.primary).frame(maxWidth: .infinity).padding(32)
                    } else if closes.isEmpty {
                        Text(L10n.text("action.no_history"))
                            .foregroundStyle(colors.onSurfaceVariant)
                            .themedCard()
                    } else {
                        ForEach(closes) { item in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.periodKey)
                                        .font(.headline.monospaced())
                                        .foregroundStyle(colors.onSurface)
                                    Text("\(outcomeLabel(item.outcome)) · \(item.count)")
                                        .font(.subheadline)
                                        .foregroundStyle(outcomeColor(item.outcome))
                                }
                                Spacer()
                                if item.delta != 0 {
                                    Text(item.delta > 0 ? "+\(item.delta)" : "\(item.delta)")
                                        .font(.headline.monospacedDigit())
                                        .foregroundStyle(item.delta > 0 ? colors.points : colors.error)
                                }
                            }
                            .themedCard(cornerRadius: 16)
                        }
                    }
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .navigationTitle("\(action.body.title) · \(L10n.text("action.history"))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.text("common.done")) { dismiss() }
                }
            }
            .task {
                do {
                    closes = try await contextRepository.loadActionHistory(contextId: contextId, actionId: action.raw.id)
                    loading = false
                } catch {
                    loading = false
                    errorMessage = ErrorMapper.message(for: error)
                }
            }
        }
    }

    private func outcomeLabel(_ outcome: String) -> String {
        switch outcome {
        case "success": L10n.text("action.outcome_success")
        case "fail": L10n.text("action.outcome_fail")
        default: L10n.text("action.outcome_neutral")
        }
    }

    private func outcomeColor(_ outcome: String) -> Color {
        switch outcome {
        case "success": colors.success
        case "fail": colors.error
        default: colors.onSurfaceVariant
        }
    }
}

// MARK: - Reward Editor Sheet

public struct RewardEditorSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let existing: DecryptedReward?
    let onSave: (Int64, Int?, RewardBodyPayload, Bool) async throws -> Void
    let onDelete: (() async throws -> Void)?

    @State private var title: String
    @State private var descriptionText: String
    @State private var icon: String
    @State private var costText: String
    @State private var unlimited: Bool
    @State private var maxClaimsText: String
    @State private var active: Bool
    @State private var busy: Bool = false
    @State private var errorMessage: String?
    @State private var showDeleteConfirm: Bool = false

    public init(
        existing: DecryptedReward?,
        onSave: @escaping (Int64, Int?, RewardBodyPayload, Bool) async throws -> Void,
        onDelete: (() async throws -> Void)? = nil
    ) {
        self.existing = existing
        self.onSave = onSave
        self.onDelete = onDelete
        _title = State(initialValue: existing?.body.title ?? "")
        _descriptionText = State(initialValue: existing?.body.description ?? "")
        _icon = State(initialValue: existing?.body.icon ?? "gift")
        _costText = State(initialValue: String(existing?.raw.cost ?? 5))
        _unlimited = State(initialValue: existing?.raw.maxClaims == nil)
        _maxClaimsText = State(initialValue: String(existing?.raw.maxClaims ?? 1))
        _active = State(initialValue: existing?.raw.active ?? true)
    }

    public var body: some View {
        let parsedCost = Int64(costText) ?? 0
        let parsedMax: Int? = unlimited ? nil : (Int(maxClaimsText) ?? 0)
        let validation = RuleValidator.validateRewardRule(RewardRule(cost: parsedCost, maxClaims: parsedMax))

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    TextField(L10n.text("reward.title_hint"), text: $title)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    TextField(L10n.text("reward.description"), text: $descriptionText, axis: .vertical)
                        .lineLimit(2...4)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    VStack(alignment: .leading, spacing: 4) {
                        Text(L10n.text("reward.cost")).font(.caption.weight(.semibold)).foregroundStyle(colors.onSurfaceVariant)
                        TextField("5", text: $costText)
                            .keyboardType(.numberPad)
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                            .onChange(of: costText) { _, val in
                                let f = String(val.filter(\.isNumber).prefix(8))
                                if f != val { costText = f }
                            }
                    }

                    Toggle(L10n.text("reward.unlimited"), isOn: $unlimited)
                        .tint(colors.primary)

                    if !unlimited {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(L10n.text("reward.limit")).font(.caption.weight(.semibold)).foregroundStyle(colors.onSurfaceVariant)
                            TextField("1", text: $maxClaimsText)
                                .keyboardType(.numberPad)
                                .padding(12)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
                                .onChange(of: maxClaimsText) { _, val in
                                    let f = String(val.filter(\.isNumber).prefix(4))
                                    if f != val { maxClaimsText = f }
                                }
                        }
                    }

                    FlowLayout(spacing: 8) {
                        ForEach(Array(ActionIcons.all.prefix(10)), id: \.name) { item in
                            SelectableChip("", symbol: item.symbol, selected: icon == item.name) {
                                icon = item.name
                            }
                        }
                    }

                    if existing != nil {
                        Toggle(L10n.text("action.active"), isOn: $active)
                            .tint(colors.primary)
                    }

                    if let validation {
                        ErrorBanner(validation.localizedMessage())
                    }
                    ErrorBanner(errorMessage)

                    HStack(spacing: 12) {
                        if existing != nil && onDelete != nil {
                            Button(role: .destructive) {
                                showDeleteConfirm = true
                            } label: {
                                Image(systemName: "trash")
                                    .foregroundStyle(colors.error)
                                    .padding(.vertical, 10)
                                    .padding(.horizontal, 14)
                            }
                            .buttonStyle(.glass)
                            .disabled(busy)
                        }
                        Button {
                            Task {
                                busy = true
                                errorMessage = nil
                                let body = RewardBodyPayload(
                                    v: 1,
                                    title: title.trimmingCharacters(in: .whitespacesAndNewlines),
                                    description: descriptionText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                        ? nil
                                        : descriptionText.trimmingCharacters(in: .whitespacesAndNewlines),
                                    icon: icon
                                )
                                do {
                                    try await onSave(parsedCost, parsedMax, body, active)
                                } catch {
                                    busy = false
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        } label: {
                            Text(L10n.text("common.save"))
                                .font(.headline)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(busy || title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || validation != nil)
                    }
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(existing == nil ? L10n.text("reward.new") : L10n.text("reward.edit"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
            .alert(L10n.text("common.delete"), isPresented: $showDeleteConfirm) {
                Button(L10n.text("common.delete"), role: .destructive) {
                    Task {
                        busy = true
                        do {
                            try await onDelete?()
                        } catch {
                            busy = false
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
                Button(L10n.text("common.cancel"), role: .cancel) {}
            } message: {
                Text(L10n.text("reward.delete_confirm"))
            }
        }
    }
}

// MARK: - Manual Points Sheet

public struct ManualPointsSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let onSubmit: (Int64, String?) async throws -> Void

    @State private var giving: Bool = true
    @State private var amountText: String = "5"
    @State private var note: String = ""
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    public var body: some View {
        let amt = Int64(amountText) ?? 0
        let valid = amt >= 1 && amt <= Int64(RuleValidator.maxPointDelta)

        NavigationStack {
            VStack(alignment: .leading, spacing: 16) {
                Picker("", selection: $giving) {
                    Text(L10n.text("points.give")).tag(true)
                    Text(L10n.text("points.take")).tag(false)
                }
                .pickerStyle(.segmented)

                VStack(alignment: .leading, spacing: 4) {
                    Text(L10n.text("points.amount")).font(.caption.weight(.semibold)).foregroundStyle(colors.onSurfaceVariant)
                    TextField("5", text: $amountText)
                        .keyboardType(.numberPad)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                        .onChange(of: amountText) { _, val in
                            let f = String(val.filter(\.isNumber).prefix(6))
                            if f != val { amountText = f }
                        }
                }

                TextField(L10n.text("points.note"), text: $note)
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                ErrorBanner(errorMessage)

                Spacer()

                Button {
                    Task {
                        busy = true
                        errorMessage = nil
                        let delta = giving ? amt : -amt
                        do {
                            try await onSubmit(delta, note)
                        } catch {
                            busy = false
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                } label: {
                    Text(L10n.text("common.done"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
                .disabled(busy || !valid)
            }
            .padding(20)
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(giving ? L10n.text("points.give") : L10n.text("points.take"))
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

// MARK: - Proof Photo Viewer Sheet

public struct ProofPhotoViewerSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let blobRef: BlobRef
    let contextRepository: ContextRepository

    @State private var imageData: Data?
    @State private var errorMessage: String?

    public var body: some View {
        NavigationStack {
            ZStack {
                colors.background.ignoresSafeArea()
                if let err = errorMessage {
                    ErrorBanner(err).padding(24)
                } else if let data = imageData, let uiImage = UIImage(data: data) {
                    Image(uiImage: uiImage)
                        .resizable()
                        .scaledToFit()
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .padding(16)
                } else {
                    ProgressView().tint(colors.primary)
                }
            }
            .navigationTitle(L10n.text("history.view_photo"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.text("common.close")) { dismiss() }
                }
            }
            .task(id: blobRef.id) {
                do {
                    imageData = try await contextRepository.loadBlobImage(ref: blobRef)
                } catch {
                    errorMessage = ErrorMapper.message(for: error)
                }
            }
        }
    }
}
