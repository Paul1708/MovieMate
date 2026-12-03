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
    @State private var expanded = false
    private static let visibleProviderCount = 3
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
        VStack(alignment: .leading, spacing: 8) {
            header

            if isRefreshing {
                ProgressView()
                    .tint(MovieMateTheme.accentLight)
                    .accessibilityLabel("Checking availability")
            }

            if let current, !current.providers.isEmpty {
                providerList(current.providers)
            }

            if failed {
                Text("Could not check availability. Check your connection or try again later.").font(.subheadline)
            } else if let current, let status = statusMessage(current) {
                Text(status).font(.subheadline)
            }

            if let current, !current.providers.isEmpty { divider }
            footer(current)
        }
        .foregroundStyle(MovieMateTheme.secondaryText)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(MovieMateTheme.card, in: RoundedRectangle(cornerRadius: MovieMateTheme.cardRadius))
        .overlay {
            RoundedRectangle(cornerRadius: MovieMateTheme.cardRadius).strokeBorder(MovieMateTheme.border)
        }
        .task(id: key) { await load(key) }
        .sheet(isPresented: $choosingCountry) {
            StreamingCountryPicker(
                selection: $region,
                onRefresh: isRefreshing || current?.status == "UNCONFIGURED" ? nil : {
                    choosingCountry = false
                    refreshCount += 1
                }
            )
        }
    }

    private var divider: some View {
        Rectangle().fill(MovieMateTheme.border).frame(height: 1)
    }

    private var header: some View {
        HStack(spacing: 9) {
            Image(systemName: "play.circle")
                .font(.system(size: 23, weight: .regular))
                .foregroundStyle(MovieMateTheme.accentLight)
                .accessibilityHidden(true)
            Text("Where to watch")
                .font(.headline)
                .foregroundStyle(MovieMateTheme.primaryText)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 4)
            Button {
                choosingCountry = true
            } label: {
                HStack(spacing: 6) {
                    Text(region)
                    Image(systemName: "chevron.down")
                        .font(.caption2.weight(.semibold))
                        .accessibilityHidden(true)
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(MovieMateTheme.primaryText)
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Streaming country: " + Self.regionLabel(region))
        }
    }

    private func providerList(_ providers: [StreamingProviderRow]) -> some View {
        let visible = expanded ? providers : Array(providers.prefix(Self.visibleProviderCount))
        let hidden = providers.count - Self.visibleProviderCount
        return VStack(spacing: 0) {
            ForEach(visible, id: \.name) { provider in
                divider
                providerRow(provider)
            }
            if hidden > 0 {
                divider
                Button {
                    expanded.toggle()
                } label: {
                    HStack(spacing: 6) {
                        Text(expanded ? "Show fewer providers" : "More providers (\(hidden))")
                        Spacer(minLength: 4)
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.caption2.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(MovieMateTheme.primaryText)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityValue(expanded ? "Expanded" : "Collapsed")
            }
        }
    }

    private func footer(_ current: IosStreamingRecord?) -> some View {
        HStack(spacing: 0) {
            let timestamp = current.flatMap { record in
                record.checkedAtEpochMillis > 0 ? Date(timeIntervalSince1970: Double(record.checkedAtEpochMillis) / 1000) : nil
            }
            Text(timestamp.map {
                "Checked \($0.formatted(date: .abbreviated, time: .shortened)) · JustWatch / TMDB"
            } ?? "JustWatch / TMDB")
            .font(.caption2)
            Spacer(minLength: 8)
            if let urlString = current?.tmdbUrl, !urlString.isEmpty, let url = URL(string: urlString) {
                Link(destination: url) {
                    Label("View on TMDB", systemImage: "arrow.up.right")
                        .font(.caption.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .foregroundStyle(MovieMateTheme.accentLight)
            }
        }
    }

    private func load(_ key: RefreshKey) async {
        isRefreshing = true
        failed = false
        if activeRegion != key.region {
            response = nil
            activeRegion = key.region
            expanded = false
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
        HStack(spacing: 10) {
            providerLogo(provider)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    providerName(provider.name)
                        .fixedSize(horizontal: true, vertical: false)
                    Spacer(minLength: 0)
                    accessBadges(provider.access)
                        .fixedSize(horizontal: true, vertical: false)
                }
                VStack(alignment: .leading, spacing: 5) {
                    providerName(provider.name)
                    accessBadges(provider.access)
                }
            }
        }
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func providerLogo(_ provider: StreamingProviderRow) -> some View {
        let url = provider.logoUrl.flatMap(URL.init(string:))
        return AsyncImage(url: url) { phase in
            if let image = phase.image {
                image.resizable().scaledToFit()
            } else {
                Text(String(provider.name.prefix(1)).uppercased())
                    .font(.caption.weight(.semibold))
            }
        }
        .frame(width: 32, height: 32)
        .background(MovieMateTheme.card, in: RoundedRectangle(cornerRadius: 7))
        .clipShape(RoundedRectangle(cornerRadius: 7))
        .accessibilityHidden(true)
    }

    private func providerName(_ name: String) -> some View {
        Text(name)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(MovieMateTheme.primaryText)
    }

    private func accessBadges(_ access: [StreamingAccess]) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 7) {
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
    let onRefresh: (() -> Void)?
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
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                if let onRefresh {
                    ToolbarItem(placement: .primaryAction) { Button("Refresh availability", action: onRefresh) }
                }
            }
        }
    }
}
