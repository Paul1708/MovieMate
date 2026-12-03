import Shared
import SwiftUI

struct StreamingAvailabilityView: View {
    let movie: MovieItem
    @EnvironmentObject private var store: MovieMateStore
    @AppStorage("streamingRegion") private var region = "DE"
    @State private var response: IosStreamingRecord?
    @State private var isRefreshing = false
    @State private var failed = false
    @State private var refreshCount = 0
    @State private var choosingCountry = false
    @State private var activeRegion = ""
    @State private var appliedRefresh = 0

    private struct RefreshKey: Hashable {
        let movieID: String
        let imdbID: String
        let title: String
        let year: String
        let mediaType: MediaType
        let region: String
        let refreshCount: Int
    }

    var body: some View {
        let key = RefreshKey(
            movieID: movie.id, imdbID: movie.imdbID, title: movie.title, year: movie.releaseYear,
            mediaType: movie.mediaType, region: region, refreshCount: refreshCount
        )
        VStack(alignment: .leading, spacing: 9) {
            MovieMateSectionTitle("Where to watch")
            HStack {
                Button(Self.regionLabel(region)) { choosingCountry = true }
                Spacer()
                Button("Refresh") { refreshCount += 1 }
                    .disabled(isRefreshing || response?.status == "UNCONFIGURED")
            }
            .font(.subheadline)
            if isRefreshing { ProgressView().accessibilityLabel("Checking availability") }
            if activeRegion == region, let response {
                providerGroup("Subscription", response.subscription)
                providerGroup("Rent", response.rent)
                providerGroup("Buy", response.buy)
                providerGroup("Free", response.free)
                providerGroup("Free with ads", response.ads)
                if let url = URL(string: response.tmdbUrl), !response.tmdbUrl.isEmpty {
                    Link("View availability on TMDB", destination: url)
                        .font(.subheadline)
                }
                if response.checkedAtEpochMillis > 0 {
                    let date = Date(timeIntervalSince1970: Double(response.checkedAtEpochMillis) / 1000)
                    Text("Last checked: \(date.formatted(date: .abbreviated, time: .shortened))")
                        .font(.caption)
                }
                if !failed, let status = statusMessage(response) {
                    Text(status).font(.caption)
                }
            }
            if failed {
                Text("Could not check availability. Check your connection or try again later.").font(.caption)
            }
            Text("Availability data: JustWatch via TMDB.").font(.caption)
        }
        .foregroundStyle(MovieMateTheme.secondaryText)
        .padding(15)
        .movieMateCard()
        .task(id: key) { await load(key) }
        .sheet(isPresented: $choosingCountry) {
            StreamingCountryPicker(selection: $region)
        }
    }

    private func load(_ key: RefreshKey) async {
        isRefreshing = true
        failed = false
        if activeRegion != key.region {
            response = nil
            activeRegion = key.region
        }
        defer {
            if !Task.isCancelled { isRefreshing = false }
        }
        do {
            let cached = try await store.streamingAvailability(
                movieID: key.movieID, region: key.region, cachedOnly: true, force: false
            )
            guard !Task.isCancelled else { return }
            response = cached
            let force = key.refreshCount != appliedRefresh
            appliedRefresh = key.refreshCount
            if cached.status == "REFRESH_REQUIRED" || force {
                let fresh = try await store.streamingAvailability(
                    movieID: key.movieID, region: key.region, cachedOnly: false, force: force
                )
                guard !Task.isCancelled else { return }
                response = fresh
            }
        } catch {
            if !Task.isCancelled { failed = true }
        }
    }

    private func statusMessage(_ response: IosStreamingRecord) -> String? {
        switch response.status {
        case "READY": response.hasOffers ? nil : "No offers reported for this country."
        case "UNCONFIGURED": "Streaming lookup is not configured in this build."
        case "UNMATCHED": "No matching title found. Edit this title and use its metadata lookup to link it."
        case "UNAVAILABLE": "Could not check availability. Check your connection or try again later."
        case "RATE_LIMITED": "Too many requests. Try again in a moment."
        default: nil
        }
    }

    private func providerGroup(_ title: String, _ providers: [String]) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            if !providers.isEmpty {
                Text(title).font(.subheadline.bold()).foregroundStyle(MovieMateTheme.primaryText)
                Text(providers.joined(separator: ", ")).font(.subheadline)
            }
        }
    }

    static func regionLabel(_ code: String) -> String {
        "\(Locale.current.localizedString(forRegionCode: code) ?? code) (\(code))"
    }
}

private struct StreamingCountryPicker: View {
    @Binding var selection: String
    @State private var query = ""
    @Environment(\.dismiss) private var dismiss

    private var countries: [String] {
        Locale.Region.isoRegions.map(\.identifier)
            .filter { query.isEmpty || StreamingAvailabilityView.regionLabel($0).localizedCaseInsensitiveContains(query) }
            .sorted {
                StreamingAvailabilityView.regionLabel($0)
                    .localizedStandardCompare(StreamingAvailabilityView.regionLabel($1)) == .orderedAscending
            }
    }

    var body: some View {
        NavigationStack {
            List(countries, id: \.self) { code in
                Button {
                    selection = code
                    dismiss()
                } label: {
                    HStack {
                        Text(StreamingAvailabilityView.regionLabel(code))
                        if code == selection {
                            Spacer()
                            Image(systemName: "checkmark").accessibilityLabel("Selected")
                        }
                    }
                }
            }
            .searchable(text: $query)
            .navigationTitle("Streaming country")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        }
    }
}
