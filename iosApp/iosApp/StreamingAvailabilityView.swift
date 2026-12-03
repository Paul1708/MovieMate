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
        let current = activeRegion == region ? response : nil
        VStack(alignment: .leading, spacing: 11) {
            HStack(spacing: 8) {
                MovieMateSectionTitle("Where to watch")
                Spacer()
                Button {
                    refreshCount += 1
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.subheadline.weight(.semibold))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(MovieMateTheme.secondaryText)
                .disabled(isRefreshing || current?.status == "UNCONFIGURED")
                .opacity(isRefreshing || current?.status == "UNCONFIGURED" ? 0.45 : 1)
                .accessibilityLabel("Refresh streaming availability")
            }

            Button {
                choosingCountry = true
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "globe")
                        .foregroundStyle(MovieMateTheme.secondaryText)
                        .accessibilityHidden(true)
                    Text(Self.regionLabel(region))
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(MovieMateTheme.secondaryText)
                        .accessibilityHidden(true)
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(MovieMateTheme.primaryText)
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
                .background(MovieMateTheme.card, in: RoundedRectangle(cornerRadius: MovieMateTheme.controlRadius))
                .overlay {
                    RoundedRectangle(cornerRadius: MovieMateTheme.controlRadius).strokeBorder(MovieMateTheme.border)
                }
            }
            .buttonStyle(.plain)
            .accessibilityHint("Choose your streaming country")

            if isRefreshing {
                ProgressView()
                    .tint(MovieMateTheme.accentLight)
                    .accessibilityLabel("Checking availability")
            }

            if let current, !current.providers.isEmpty {
                VStack(spacing: 0) {
                    ForEach(Array(current.providers.enumerated()), id: \.element.name) { index, provider in
                        if index > 0 { Rectangle().fill(MovieMateTheme.border).frame(height: 1) }
                        providerRow(provider)
                    }
                }
            }

            if failed {
                Text("Could not check availability. Check your connection or try again later.").font(.subheadline)
            } else if let current, let status = statusMessage(current) {
                Text(status).font(.subheadline)
            }

            if let current, !current.providers.isEmpty {
                Rectangle().fill(MovieMateTheme.border).frame(height: 1)
            }
            VStack(alignment: .leading, spacing: 4) {
                if let current, current.checkedAtEpochMillis > 0 {
                    let date = Date(timeIntervalSince1970: Double(current.checkedAtEpochMillis) / 1000)
                    Text("Checked \(date.formatted(date: .abbreviated, time: .shortened))")
                }
                Text("Availability: JustWatch via TMDB")
            }
            .font(.caption)

            if let urlString = current?.tmdbUrl, !urlString.isEmpty, let url = URL(string: urlString) {
                Link(destination: url) {
                    Label("View on TMDB", systemImage: "arrow.up.right")
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .foregroundStyle(MovieMateTheme.accentLight)
            }
        }
        .foregroundStyle(MovieMateTheme.secondaryText)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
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

    private func providerRow(_ provider: StreamingProviderRow) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                providerName(provider.name)
                    .fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 0)
                accessBadges(provider.access)
                    .fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 6) {
                providerName(provider.name)
                accessBadges(provider.access)
            }
        }
        .padding(.vertical, 9)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func providerName(_ name: String) -> some View {
        Text(name)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(MovieMateTheme.primaryText)
    }

    private func accessBadges(_ access: [StreamingAccess]) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 4) {
                ForEach(access, id: \.name) { accessBadge($0) }
            }
            VStack(alignment: .leading, spacing: 4) {
                ForEach(access, id: \.name) { accessBadge($0) }
            }
        }
    }

    private func accessBadge(_ access: StreamingAccess) -> some View {
        Text(access.label)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(access.isIncluded ? MovieMateTheme.accentLight : MovieMateTheme.secondaryText)
            .padding(.horizontal, 7)
            .padding(.vertical, 4)
            .background(access.isIncluded ? MovieMateTheme.accentContainer : MovieMateTheme.card,
                        in: RoundedRectangle(cornerRadius: 6))
            .overlay {
                RoundedRectangle(cornerRadius: 6).strokeBorder(MovieMateTheme.border)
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
