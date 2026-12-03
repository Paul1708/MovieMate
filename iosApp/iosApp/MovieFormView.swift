import PhotosUI
import SwiftUI
import UIKit

struct MovieFormView: View {
    @EnvironmentObject private var store: MovieMateStore
    @Binding var editor: MovieEditorState
    let categories: [CategoryItem]
    @Binding var isFetching: Bool
    let onAddCategory: (String, String) async throws -> CategoryItem?
    var suggestsCategory = false
    var savedPoster: (movieID: String, source: String)? = nil

    @State private var selectedPoster: PhotosPickerItem?
    @State private var isAddingCategory = false
    @State private var posterError: String?
    @State private var fetchedPosterURL: String?
    @State private var lookupRequest: LookupRequest?
    @State private var searchResults: MovieSearchResults?
    @State private var lookupError: String?

    private struct LookupRequest: Equatable {
        let title: String
        let year: String
        let imdbID: String?
        let mediaType: MediaType
    }

    var body: some View {
        VStack(spacing: 18) {
            posterPicker
            if let fetchedPosterURL, OfflinePosterStore.isCustomSource(editor.posterURL) {
                Button {
                    editor.posterURL = fetchedPosterURL
                    selectedPoster = nil
                    self.fetchedPosterURL = nil
                } label: {
                    Label("Use fetched poster", systemImage: "photo")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(MovieMateTheme.accentLight)
                }
                .buttonStyle(.plain)
                .accessibilityHint("Replaces the selected cover after you save.")
            }

            VStack(spacing: 12) {
                Picker("Type", selection: identityBinding(\.mediaType)) {
                    ForEach(MediaType.allCases) { type in
                        Text(type.title).tag(type)
                    }
                }
                .pickerStyle(.segmented)

                HStack(alignment: .bottom, spacing: 10) {
                    labeledField("Title *") {
                        TextField("Title", text: identityBinding(\.title))
                            .textInputAutocapitalization(.words)
                            .movieMateInput()
                    }

                    Button {
                        startLookup()
                    } label: {
                        Group {
                            if isFetching {
                                ProgressView().tint(MovieMateTheme.primaryText)
                            } else {
                                Label("Fetch", systemImage: "magnifyingglass")
                                    .font(.subheadline.bold())
                            }
                        }
                        .frame(width: 90, height: 46)
                        .foregroundStyle(MovieMateTheme.primaryText)
                        .background(MovieMateTheme.accent)
                        .clipShape(RoundedRectangle(cornerRadius: MovieMateTheme.controlRadius))
                    }
                    .buttonStyle(.plain)
                    .disabled(editor.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isFetching)
                    .opacity(editor.title.isEmpty ? 0.55 : 1)
                }

                if let lookupError {
                    Label(lookupError, systemImage: "exclamationmark.triangle.fill")
                        .font(.caption)
                        .foregroundStyle(MovieMateTheme.destructive)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                categorySelector

                HStack(spacing: 12) {
                    labeledField("Year") {
                        TextField("2026", text: identityBinding(\.releaseYear))
                            .keyboardType(.numberPad)
                            .movieMateInput()
                    }
                    labeledField(editor.mediaType == .series ? "Seasons" : "Runtime") {
                        TextField(
                            editor.mediaType == .series ? "IMDb season count" : "120 min",
                            text: editor.mediaType == .series ? $editor.totalSeasons : $editor.runtimeMinutes
                        )
                            .keyboardType(.numberPad)
                            .movieMateInput()
                    }
                }

                HStack(spacing: 12) {
                    labeledField("User rating") {
                        TextField("1–10", text: $editor.userRating)
                            .keyboardType(.numberPad)
                            .movieMateInput()
                    }
                    labeledField("IMDb rating") {
                        TextField("0.0–10.0", text: $editor.imdbRating)
                            .keyboardType(.decimalPad)
                            .movieMateInput()
                    }
                }
            }

            Toggle(isOn: $editor.isWatched) {
                Label("Already watched", systemImage: editor.isWatched ? "checkmark.circle.fill" : "circle")
                    .font(.subheadline.bold())
                    .foregroundStyle(MovieMateTheme.primaryText)
            }
            .tint(MovieMateTheme.accent)
            .padding(14)
            .movieMateCard()

            labeledField("Description") {
                TextField("Add a short description", text: $editor.description, axis: .vertical)
                    .lineLimit(4...8)
                    .movieMateInput()
            }

            labeledField("Comment") {
                TextField("Add a personal note", text: $editor.comment, axis: .vertical)
                    .lineLimit(3...6)
                    .movieMateInput()
            }

            watchProvidersEditor
        }
        .sheet(isPresented: $isAddingCategory) {
            AddCategorySheet(onSave: onAddCategory) { category in
                editor.categoryID = category.id
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(item: $searchResults) { results in
            MovieMatchSheet(results: results) { match in
                searchResults = nil
                startLookup(imdbID: match.id)
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .task(id: lookupRequest) {
            if let request = lookupRequest {
                await fetchMetadata(request)
            }
        }
        .onDisappear {
            lookupRequest = nil
            isFetching = false
        }
        .onChange(of: editor.mediaType) {
            lookupRequest = nil
            searchResults = nil
            lookupError = nil
            isFetching = false
            editor.runtimeMinutes = ""
            editor.totalSeasons = ""
        }
        .onChange(of: selectedPoster) { _, item in
            guard let item else { return }
            Task { await importPoster(item) }
        }
    }

    private func identityBinding<Value: Equatable>(_ keyPath: WritableKeyPath<MovieEditorState, Value>) -> Binding<Value> {
        Binding(
            get: { editor[keyPath: keyPath] },
            set: { newValue in
                if editor[keyPath: keyPath] != newValue {
                    editor.imdbID = ""
                    fetchedPosterURL = nil
                }
                editor[keyPath: keyPath] = newValue
            }
        )
    }

    private func startLookup(imdbID: String? = nil) {
        let title = editor.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !isFetching, !title.isEmpty else { return }
        lookupError = nil
        fetchedPosterURL = nil
        isFetching = true
        lookupRequest = LookupRequest(title: title, year: editor.releaseYear, imdbID: imdbID, mediaType: editor.mediaType)
    }

    private func fetchMetadata(_ request: LookupRequest) async {
        defer {
            if lookupRequest == request {
                lookupRequest = nil
                isFetching = false
            }
        }

        do {
            let imdbID: String
            if let selectedID = request.imdbID {
                imdbID = selectedID
            } else {
                let results = try await store.searchMovieMetadata(title: request.title, year: request.year, mediaType: request.mediaType)
                guard isCurrent(request) else { return }
                guard let firstMatch = results.matches.first else {
                    lookupError = "No matches found. Try another title or year."
                    return
                }
                guard results.totalResults == 1, results.matches.count == 1 else {
                    searchResults = results
                    return
                }
                imdbID = firstMatch.id
            }

            let details = try await store.fetchMovieData(imdbID: imdbID, mediaType: request.mediaType)
            guard isCurrent(request) else { return }
            guard let details else {
                lookupError = "No details found for this title."
                return
            }

            if !details.title.isEmpty { editor.title = details.title }
            if !details.description.isEmpty { editor.description = details.description }
            if !details.releaseYear.isEmpty { editor.releaseYear = details.releaseYear }
            let poster = OfflinePosterStore.afterMetadataFetch(current: editor.posterURL, fetched: details.posterURL)
            editor.posterURL = poster.source
            fetchedPosterURL = poster.alternative
            if request.mediaType == .series {
                if !details.totalSeasons.isEmpty { editor.totalSeasons = details.totalSeasons }
            } else if !details.runtimeMinutes.isEmpty {
                editor.runtimeMinutes = details.runtimeMinutes
            }
            if !details.imdbRating.isEmpty { editor.imdbRating = details.imdbRating }
            editor.imdbID = imdbID

            if suggestsCategory, editor.categoryID.isEmpty,
               let match = categories.first(where: { category in
                   details.genres.contains { $0.localizedCaseInsensitiveCompare(category.name) == .orderedSame }
               }) {
                editor.categoryID = match.id
            }
        } catch {
            if isCurrent(request) { lookupError = MovieMateStore.message(for: error) }
        }
    }

    private func isCurrent(_ request: LookupRequest) -> Bool {
        !Task.isCancelled && lookupRequest == request &&
            editor.title.trimmingCharacters(in: .whitespacesAndNewlines) == request.title &&
            editor.releaseYear == request.year && editor.mediaType == request.mediaType
    }

    private var posterPicker: some View {
        ZStack(alignment: .bottom) {
            MoviePosterView(
                source: editor.posterURL,
                cornerRadius: MovieMateTheme.cardRadius,
                movieID: editor.posterURL == savedPoster?.source ? savedPoster?.movieID : nil
            )
                .frame(maxWidth: .infinity)
                .frame(height: 220)

            LinearGradient(
                colors: [.clear, MovieMateTheme.background.opacity(0.9)],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: 95)

            PhotosPicker(selection: $selectedPoster, matching: .images) {
                Label(editor.posterURL.isEmpty ? "Add poster" : "Change poster", systemImage: "photo.fill")
                    .font(.subheadline.bold())
                    .foregroundStyle(MovieMateTheme.primaryText)
                    .padding(.horizontal, 18)
                    .frame(height: 42)
                    .background(MovieMateTheme.accent)
                    .clipShape(Capsule())
                    .padding(.bottom, 18)
            }
            .accessibilityLabel(editor.posterURL.isEmpty ? "Add poster" : "Change poster")
        }
        .overlay {
            RoundedRectangle(cornerRadius: MovieMateTheme.cardRadius)
                .stroke(MovieMateTheme.border, lineWidth: 1)
        }
        .overlay(alignment: .topTrailing) {
            if !editor.posterURL.isEmpty {
                Button {
                    editor.posterURL = ""
                    fetchedPosterURL = nil
                    selectedPoster = nil
                } label: {
                    Image(systemName: "xmark")
                        .font(.caption.bold())
                        .foregroundStyle(MovieMateTheme.primaryText)
                        .frame(width: 32, height: 32)
                        .background(.black.opacity(0.65))
                        .clipShape(Circle())
                        .padding(10)
                }
                .accessibilityLabel("Remove poster")
            }
        }
        .overlay(alignment: .topLeading) {
            if let posterError {
                Text(posterError)
                    .font(.caption)
                    .foregroundStyle(MovieMateTheme.destructive)
                    .padding(12)
            }
        }
    }

    private var categorySelector: some View {
        VStack(alignment: .leading, spacing: 7) {
            MovieMateSectionTitle("Category")
            HStack(spacing: 10) {
                Menu {
                    Button("No category") { editor.categoryID = "" }
                    ForEach(categories) { category in
                        Button {
                            editor.categoryID = category.id
                        } label: {
                            Label(category.name, systemImage: categorySymbol(for: category.iconKey))
                        }
                    }
                } label: {
                    HStack {
                        if let selected = categories.first(where: { $0.id == editor.categoryID }) {
                            Label(selected.name, systemImage: categorySymbol(for: selected.iconKey))
                        } else {
                            Label("No category", systemImage: "film")
                        }
                        Spacer()
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.caption.bold())
                            .foregroundStyle(MovieMateTheme.secondaryText)
                    }
                    .foregroundStyle(MovieMateTheme.primaryText)
                    .movieMateInput()
                }

                Button {
                    isAddingCategory = true
                } label: {
                    Image(systemName: "plus")
                        .font(.headline.bold())
                        .foregroundStyle(MovieMateTheme.primaryText)
                        .frame(width: 46, height: 46)
                        .background(MovieMateTheme.accent)
                        .clipShape(RoundedRectangle(cornerRadius: MovieMateTheme.controlRadius))
                }
                .accessibilityLabel("Add category")
            }
        }
    }

    private var watchProvidersEditor: some View {
        VStack(alignment: .leading, spacing: 10) {
            MovieMateSectionTitle("Watch providers")

            if !editor.watchProviders.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(editor.watchProviders, id: \.self) { provider in
                            HStack(spacing: 6) {
                                Text(provider)
                                Button {
                                    editor.watchProviders.removeAll(where: { $0 == provider })
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                }
                                .accessibilityLabel("Remove \(provider)")
                            }
                            .font(.caption.bold())
                            .foregroundStyle(MovieMateTheme.accentLight)
                            .padding(.horizontal, 11)
                            .frame(height: 32)
                            .background(MovieMateTheme.accentContainer)
                            .clipShape(Capsule())
                        }
                    }
                }
            }

            HStack(spacing: 10) {
                TextField("Netflix, cinema, …", text: $editor.watchProviderInput)
                    .submitLabel(.done)
                    .onSubmit(addWatchProvider)
                    .movieMateInput()
                Button(action: addWatchProvider) {
                    Image(systemName: "plus")
                        .font(.headline.bold())
                        .foregroundStyle(MovieMateTheme.primaryText)
                        .frame(width: 46, height: 46)
                        .background(MovieMateTheme.accent)
                        .clipShape(RoundedRectangle(cornerRadius: MovieMateTheme.controlRadius))
                }
                .disabled(editor.watchProviderInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .accessibilityLabel("Add watch provider")
            }
        }
    }

    private func labeledField<Content: View>(
        _ title: String,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            MovieMateSectionTitle(title)
            content()
        }
        .frame(maxWidth: .infinity)
    }

    private func addWatchProvider() {
        let value = editor.watchProviderInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, !editor.watchProviders.contains(value) else { return }
        editor.watchProviders.append(value)
        editor.watchProviderInput = ""
    }

    private func importPoster(_ item: PhotosPickerItem) async {
        do {
            guard let data = try await item.loadTransferable(type: Data.self),
                  let image = UIImage(data: data),
                  let jpeg = image.movieMatePortableJPEG(maxDimension: 1400, quality: 0.82) else {
                guard selectedPoster == item else { return }
                posterError = "The selected image could not be loaded."
                return
            }
            guard selectedPoster == item else { return }
            editor.posterURL = "data:image/jpeg;base64,\(jpeg.base64EncodedString())"
            posterError = nil
        } catch {
            guard selectedPoster == item else { return }
            posterError = "The selected image could not be loaded."
        }
    }
}

private struct MovieMatchSheet: View {
    @Environment(\.dismiss) private var dismiss
    let results: MovieSearchResults
    let onSelect: (MovieSearchMatch) -> Void

    var body: some View {
        NavigationStack {
            ZStack {
                MovieMateBackground()
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 10) {
                        if results.totalResults > results.matches.count {
                            Text("Showing the first \(results.matches.count) of \(results.totalResults) matches. Add a year or refine the title to narrow the search.")
                                .font(.footnote)
                                .foregroundStyle(MovieMateTheme.secondaryText)
                        }
                        ForEach(results.matches) { match in
                            Button {
                                onSelect(match)
                            } label: {
                                HStack(spacing: 12) {
                                    MoviePosterView(source: match.posterURL)
                                        .frame(width: 42, height: 62)
                                        .accessibilityHidden(true)
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(match.title).font(.headline)
                                            .foregroundStyle(MovieMateTheme.primaryText)
                                        if !match.year.isEmpty {
                                            Text(match.year).font(.subheadline)
                                                .foregroundStyle(MovieMateTheme.secondaryText)
                                        }
                                    }
                                    Spacer()
                                }
                                .padding(8)
                                .contentShape(Rectangle())
                                .movieMateCard()
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(MovieMateTheme.horizontalPadding)
                }
            }
            .navigationTitle("Choose a match")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .tint(MovieMateTheme.accentLight)
        }
        .preferredColorScheme(.dark)
    }
}

struct AddCategorySheet: View {
    let onSave: (String, String) async throws -> CategoryItem?
    let onCreated: (CategoryItem) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var iconKey = "other"
    @State private var isSaving = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ZStack {
                MovieMateBackground()
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        MovieMateSectionTitle("Name")
                        TextField("Category name", text: $name)
                            .textInputAutocapitalization(.words)
                            .movieMateInput()

                        MovieMateSectionTitle("Icon")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 66), spacing: 10)], spacing: 10) {
                            ForEach(categoryIconOptions) { option in
                                Button {
                                    iconKey = option.id
                                } label: {
                                    Image(systemName: option.symbol)
                                        .font(.system(size: 20, weight: .semibold))
                                        .foregroundStyle(iconKey == option.id ? MovieMateTheme.primaryText : MovieMateTheme.secondaryText)
                                        .frame(width: 62, height: 54)
                                        .background(iconKey == option.id ? MovieMateTheme.accent : MovieMateTheme.card)
                                        .clipShape(RoundedRectangle(cornerRadius: 11))
                                        .overlay {
                                            RoundedRectangle(cornerRadius: 11)
                                                .stroke(MovieMateTheme.border, lineWidth: iconKey == option.id ? 0 : 1)
                                        }
                                }
                                .accessibilityLabel(option.title)
                            }
                        }

                        if let errorMessage {
                            Text(errorMessage)
                                .font(.caption)
                                .foregroundStyle(MovieMateTheme.destructive)
                        }
                    }
                    .padding(MovieMateTheme.horizontalPadding)
                }
            }
            .navigationTitle("New category")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(isSaving ? "Saving…" : "Save") {
                        Task { await save() }
                    }
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isSaving)
                }
            }
            .tint(MovieMateTheme.accentLight)
            .toolbarBackground(MovieMateTheme.backgroundTop, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
        }
        .preferredColorScheme(.dark)
    }

    private func save() async {
        isSaving = true
        defer { isSaving = false }
        do {
            if let category = try await onSave(name, iconKey) {
                onCreated(category)
            }
            dismiss()
        } catch {
            errorMessage = MovieMateStore.message(for: error)
        }
    }
}

private extension UIImage {
    func movieMatePortableJPEG(maxDimension: CGFloat, quality: CGFloat) -> Data? {
        let largestSide = max(size.width, size.height)
        guard largestSide > 0 else { return nil }
        let scale = min(1, maxDimension / largestSide)
        let targetSize = CGSize(width: size.width * scale, height: size.height * scale)
        let renderer = UIGraphicsImageRenderer(size: targetSize)
        let rendered = renderer.image { _ in
            draw(in: CGRect(origin: .zero, size: targetSize))
        }

        var currentQuality = quality
        while currentQuality >= 0.42 {
            guard let data = rendered.jpegData(compressionQuality: currentQuality) else {
                return nil
            }
            if data.count <= 3 * 1024 * 1024 {
                return data
            }
            currentQuality -= 0.08
        }
        return nil
    }
}
